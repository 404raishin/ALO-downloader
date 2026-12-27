package com.alo.downloader.core.router

import com.alo.downloader.core.engine.GalleryDlArgs
import com.alo.downloader.core.engine.YtDlpArgs
import com.alo.downloader.core.engine.YtDlpOutput
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.DownloadOptionsCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProfileLinksTest {
    @Test
    fun `knows whole profiles`() {
        for (url in listOf(
            "https://www.instagram.com/some.user/", "https://www.instagram.com/some.user/reels/", "https://www.threads.com/@user",
            "https://x.com/user", "https://twitter.com/user/media", "https://www.tiktok.com/@user", "https://www.youtube.com/@user",
            "https://www.youtube.com/channel/UCabc/videos", "https://www.youtube.com/playlist?list=PL1", "https://www.pinterest.com/user/board/",
            "https://user.tumblr.com/", "https://www.pixiv.net/en/users/123", "https://www.deviantart.com/user/gallery",
            "https://www.flickr.com/photos/user/", "https://weibo.com/u/123", "https://www.reddit.com/r/pics/", "https://www.reddit.com/user/someone",
            "https://www.facebook.com/page/photos",
        )) assertTrue(url, ProfileLinks.isProfile(url))
    }

    @Test
    fun `a single post is no profile`() {
        for (url in listOf(
            "https://www.instagram.com/p/ABCDE1/", "https://www.instagram.com/some.user/reel/ABCDE1/", "https://www.instagram.com/stories/some.user/1/",
            "https://www.threads.com/@user/post/ABCDE1", "https://x.com/user/status/1", "https://t.co/abc", "https://www.tiktok.com/@user/video/1",
            "https://vm.tiktok.com/ZM1/", "https://www.youtube.com/watch?v=1", "https://youtu.be/abc", "https://www.youtube.com/shorts/abc",
            "https://www.pinterest.com/pin/123/", "https://pin.it/abc", "https://user.tumblr.com/post/123456789012/title",
            "https://www.pixiv.net/en/artworks/123", "https://www.deviantart.com/user/art/Title-1", "https://www.flickr.com/photos/user/123456/",
            "https://www.reddit.com/r/pics/comments/abc/title/", "https://www.reddit.com/r/pics/s/abc", "https://redd.it/abc",
            "https://www.facebook.com/page/videos/123/", "https://www.facebook.com/reel/1", "https://example.com/user",
        )) assertFalse(url, ProfileLinks.isProfile(url))
    }

    @Test
    fun `both engines take a profile in parts`() {
        val url = "https://x.com/user/media"
        val dir = File("/w")
        val second = DownloadOptions(profileLimit = 50, profileOffset = 50)
        assertEquals("51-100", GalleryDlArgs.build(url, second, dir).after("--range"))
        assertEquals("51:100", YtDlpArgs.build(second, dir, url = url).after("--playlist-items"))
        assertNull(GalleryDlArgs.build("https://x.com/user/status/1", second, dir).after("--range"))
        assertNull(YtDlpArgs.build(DownloadOptions(), dir, url = url).after("--playlist-items"))
        // What the user ticked wins.
        val ticked = second.copy(downloadPlaylist = true, playlistItems = "3")
        assertEquals(listOf("--range", "3"), GalleryDlArgs.build(url, ticked, dir).let { a -> a.filterIndexed { i, x -> x == "--range" || a.getOrNull(i - 1) == "--range" } })
        assertEquals(1, YtDlpArgs.build(ticked, dir, url = url).count { it == "--playlist-items" })
    }

    @Test
    fun `goes on inside the tabs of a bare channel`() {
        fun tabs(channel: String) = listOf("$channel/videos", "$channel/shorts", "$channel/streams")
        assertEquals(tabs("https://www.youtube.com/@user"), ProfileLinks.continueUrls("https://www.youtube.com/@user?si=x"))
        assertEquals(tabs("https://www.youtube.com/channel/UC1"), ProfileLinks.continueUrls("https://www.youtube.com/channel/UC1/"))
        for (url in listOf("https://www.youtube.com/@user/shorts", "https://x.com/user")) assertEquals(listOf(url), ProfileLinks.continueUrls(url))
    }

    @Test
    fun `reads how many items yt-dlp takes`() {
        assertEquals(50, YtDlpOutput.playlistTotal("[download] Downloading item 3 of 50"))
        assertNull(YtDlpOutput.playlistTotal("[download]  50.0% of 3MiB"))
    }

    @Test
    fun `the part is stored with the task`() {
        val o = DownloadOptions(profileLimit = 50, profileOffset = 100, profileNext = 150)
        assertEquals(o, DownloadOptionsCodec.decode(DownloadOptionsCodec.encode(o)))
    }

    private fun List<String>.after(name: String): String? = indexOf(name).takeIf { it >= 0 }?.let { get(it + 1) }
}
