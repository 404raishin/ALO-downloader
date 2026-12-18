package com.alo.downloader.core.picker

import com.alo.downloader.core.engine.GalleryDlArgs
import com.alo.downloader.core.media.MediaInfoParser
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.telegram.TelegramEmbedParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MediaListingsTest {

    /** Trimmed output of `yt-dlp --dump-single-json --flat-playlist` on a page with two <video> tags. */
    private val ytDlpPage = """
        {"id": "index", "title": "Test page", "_type": "playlist", "entries": [
          {"id": "index-1", "title": "Test page (1)", "url": "http://example.com/clip1.mp4", "ext": "mp4",
           "thumbnail": "http://example.com/p1.jpg", "playlist_index": 1, "webpage_url": "http://example.com/index.html"},
          null,
          {"id": "index-3", "title": "Test page (3)", "url": "http://example.com/clip3.webm", "ext": "webm",
           "width": 640, "height": 360, "duration": 12.5, "filesize_approx": 123456, "playlist_index": 3,
           "webpage_url": "http://example.com/index.html"},
          {"_type": "url", "ie_key": "Youtube", "id": "abc", "url": "https://www.youtube.com/watch?v=abc", "title": "Embedded", "playlist_index": 4}
        ], "webpage_url": "http://example.com/index.html", "extractor_key": "Generic"}
    """.trimIndent()

    @Test
    fun `yt-dlp playlist entries keep their own numbers`() {
        val listing = MediaListings.fromYtDlp(MediaInfoParser.parse(ytDlpPage)!!)
        assertEquals(EngineType.YT_DLP, listing.engine)
        assertEquals("Test page", listing.title)
        assertEquals(listOf(1, 3, 4), listing.items.map { it.index })
        val first = listing.items[0]
        assertEquals(MediaKind.VIDEO, first.kind)
        assertEquals("http://example.com/clip1.mp4", first.url)
        assertEquals("http://example.com/p1.jpg", first.thumbnailUrl)
        val third = listing.items[1]
        assertEquals(640, third.width)
        assertEquals(360, third.height)
        assertEquals(12L, third.durationSeconds)
        assertEquals(123456L, third.sizeBytes)
        // A flat (unresolved) embed from another site counts as a video.
        assertEquals(MediaKind.VIDEO, listing.items[2].kind)
    }

    @Test
    fun `a single yt-dlp video is a one item listing`() {
        val info = MediaInfoParser.parse("""{"id":"x","title":"Clip","duration":3,"thumbnail":"https://e/t.jpg","webpage_url":"https://e/v"}""")!!
        val listing = MediaListings.fromYtDlp(info)
        assertEquals(1, listing.items.size)
        assertEquals(1, listing.items[0].index)
        assertEquals("Clip", listing.items[0].title)
    }

    /** Real output of `gallery-dl -j -o output.jsonl=true generic:http://127.0.0.1/index.html`. */
    private val galleryDlLines = listOf(
        """[2,{"title":"Test page","path":"index.html","pageurl":"http://127.0.0.1/index.html","count":5,"category":"generic","subcategory":"127.0.0.1"}]""",
        """[3,"http://127.0.0.1/clip1.mp4",{"title":"Test page","num":1,"imageurl":"http://127.0.0.1/clip1.mp4","filename":"clip1","extension":"mp4"}]""",
        """[3,"http://127.0.0.1/clip2.webm",{"title":"Test page","num":2,"filename":"clip2","extension":"webm"}]""",
        """[3,"http://127.0.0.1/icon.png",{"title":"Test page","num":3,"filename":"icon","extension":"png","width":16,"height":16}]""",
        """[3,"http://127.0.0.1/anim.gif",{"title":"Test page","num":4,"filename":"anim","extension":"gif","filesize":43}]""",
        """[3,"http://127.0.0.1/p1.jpg",{"title":"Test page","num":5,"filename":"p1","extension":"jpg"}]""",
    )

    @Test
    fun `gallery-dl json lines become numbered items`() {
        val parsed = MediaListings.fromGalleryDl(listOf("[gallery-dl][warning] noise", "") + galleryDlLines)
        assertFalse(parsed.hasChildLinks)
        val listing = parsed.listing
        assertEquals(EngineType.GALLERY_DL, listing.engine)
        assertEquals("Test page", listing.title)
        assertEquals(listOf(1, 2, 3, 4, 5), listing.items.map { it.index })
        assertEquals(
            listOf(MediaKind.VIDEO, MediaKind.VIDEO, MediaKind.IMAGE, MediaKind.GIF, MediaKind.IMAGE),
            listing.items.map { it.kind },
        )
        assertEquals("clip1.mp4", listing.items[0].title)
        assertNull(listing.items[0].thumbnailUrl)
        assertEquals("http://127.0.0.1/p1.jpg", listing.items[4].thumbnailUrl)
        assertEquals(16, listing.items[2].width)
        assertEquals(43L, listing.items[3].sizeBytes)
        // The icon and the 43-byte GIF are left unticked.
        assertEquals(setOf(1, 2, 5), PickerRules.defaultSelection(listing.items))
    }

    @Test
    fun `gallery-dl child links are flagged`() {
        val parsed = MediaListings.fromGalleryDl(
            listOf(
                """[6,"https://example.org/album/1",{"category":"x"}]""",
                """[3,"https://example.org/a.jpg",{"extension":"jpg"}]""",
            ),
        )
        assertTrue(parsed.hasChildLinks)
        assertEquals(1, parsed.listing.items.size)
    }

    @Test
    fun `gallery-dl ytdl urls are videos`() {
        val parsed = MediaListings.fromGalleryDl(listOf("""[3,"ytdl:https://example.org/v/1",{"extension":null}]"""))
        assertEquals(MediaKind.VIDEO, parsed.listing.items.single().kind)
        assertEquals("https://example.org/v/1", parsed.listing.items.single().url)
    }

    @Test
    fun `telegram preview keeps order, type and video stills`() {
        val html = """
            <div class="tgme_widget_message_grouped_wrap">
              <a class="tgme_widget_message_photo_wrap grouped" style="background-image:url('https://cdn/1.jpg')"></a>
              <a class="tgme_widget_message_video_player grouped" href="#">
                <i class="tgme_widget_message_video_thumb" style="background-image:url('https://cdn/2-thumb.jpg?a=1&amp;b=2')"></i>
                <video src="https://cdn/2.mp4?token=x" class="tgme_widget_message_video js-message_video"></video>
              </a>
              <a class="tgme_widget_message_photo_wrap grouped" style="background-image:url('https://cdn/3.jpg')"></a>
            </div>
        """.trimIndent()
        val embed = TelegramEmbedParser.parse(html)
        assertEquals(listOf("https://cdn/1.jpg", "https://cdn/2.mp4?token=x", "https://cdn/3.jpg"), embed.mediaUrls)
        val listing = MediaListings.fromTelegramPreview(embed.files, "Channel")
        assertEquals(EngineType.TELEGRAM, listing.engine)
        assertEquals(listOf(MediaKind.IMAGE, MediaKind.VIDEO, MediaKind.IMAGE), listing.items.map { it.kind })
        assertEquals("https://cdn/2-thumb.jpg?a=1&b=2", listing.items[1].thumbnailUrl)
        assertEquals("https://cdn/1.jpg", listing.items[0].thumbnailUrl)
        assertEquals(listOf(1, 2, 3), listing.items.map { it.index })
    }

    @Test
    fun `telegram files from TDLib`() {
        val listing = MediaListings.fromTelegramFiles(
            listOf(
                MediaListings.NamedFile("clip.mp4", 5_000_000),
                MediaListings.NamedFile("telegram_1_2.jpg", 0),
                MediaListings.NamedFile("archive.zip", 10),
            ),
            null,
        )
        assertEquals(listOf(MediaKind.VIDEO, MediaKind.IMAGE, MediaKind.OTHER), listing.items.map { it.kind })
        assertEquals(5_000_000L, listing.items[0].sizeBytes)
        assertNull(listing.items[1].sizeBytes)
    }

    @Test
    fun `gallery-dl list arguments`() {
        val args = GalleryDlArgs.listArgs(
            "https://example.org/g/1",
            DownloadOptions(proxy = "socks5://h:1", forceIpv4 = true, downloadPlaylist = true, playlistItems = "2"),
            File("/tmp/c.txt"),
        )
        assertEquals(listOf("-j", "-o", "output.jsonl=true"), args.take(3))
        assertTrue(args.containsAll(listOf("--cookies", "/tmp/c.txt", "--proxy", "socks5://h:1", "--force-ipv4")))
        assertFalse("--range" in args)
        assertFalse("--directory" in args)
        assertEquals("https://example.org/g/1", args.last())
    }
}
