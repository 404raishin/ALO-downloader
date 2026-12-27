package com.alo.downloader.core.instagram

import com.alo.downloader.core.instagram.InstagramLinks.Kind
import com.alo.downloader.core.instagram.InstagramLinks.Page
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.router.EngineRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstagramListTest {
    private val ig = "https://www.instagram.com"
    private val th = "https://www.threads.com"

    @Test
    fun `reads what a link lists`() {
        assertEquals(Page(Kind.PROFILE, "some.user"), InstagramLinks.page("$ig/Some.User/?igsh=x"))
        assertEquals(Page(Kind.REELS, "some.user"), InstagramLinks.page("$ig/some.user/reels/"))
        assertEquals(Page(Kind.TAGGED, "some.user"), InstagramLinks.page("$ig/some.user/tagged/"))
        assertEquals(Page(Kind.STORY, "some.user", "123"), InstagramLinks.page("$ig/stories/some.user/123/"))
        assertEquals(Page(Kind.HIGHLIGHT, ""), InstagramLinks.page("$ig/stories/highlights/123/"))
        assertEquals(Page(Kind.THREADS, "some.user"), InstagramLinks.page("$th/@some.user"))
        for (url in listOf("$ig/p/ABCDE1/", "$ig/some.user/p/ABCDE1/", "$ig/explore/", "$ig/reels/audio/1/", "$ig/", "$th/@a/post/ABCDE1", "$th/search", "https://x.com/user")) {
            assertNull(url, InstagramLinks.page(url))
        }
    }

    @Test
    fun `a Threads post goes to the browser only`() {
        assertEquals("DAbc_12", InstagramLinks.shortcode("$th/@some.user/post/DAbc_12?xmt=1"))
        assertEquals("DAbc_12", InstagramLinks.shortcode("https://www.threads.net/t/DAbc_12/"))
        assertFalse(InstagramLinks.isPost("$th/@some.user"))
        assertEquals(listOf(EngineType.INSTAGRAM), EngineRouter.route("$th/@some.user/post/DAbc_12"))
    }

    @Test
    fun `Threads pages explain themselves`() {
        fun failed(href: String, login: Boolean) =
            (InstagramPage.read(InstagramPageRaw("""{"href":"$href","item":null}""", 0, true, hadLogin = login)) as InstagramPageResult.Failed)
        assertEquals(FailureReason.LOGIN_REQUIRED, failed("$th/login?next=x", login = false).reason)
        assertEquals(FailureReason.COOKIE_EXPIRED, failed("$th/login", login = true).reason)
        assertEquals(FailureReason.NO_MEDIA, failed("$th/", login = false).reason)
        val text = InstagramPage.read(InstagramPageRaw("""{"href":"$th/@a/post/AAAAA","item":{"code":"AAAAA","files":[]}}""", 0, true)) as InstagramPageResult.Failed
        assertTrue(text.final)
    }

    private fun file(name: String, video: Boolean = false, url: String? = "https://cdn/$name") = ListedFile(url, "https://cdn/t-$name", video, 100, 200)

    private fun post(code: String, vararg files: ListedFile, complete: Boolean = true) = ListedPost(code, code, "some.user", "Hi", complete, files.toList())

    private val profile = ListedProfile("$ig/some.user/", Page(Kind.PROFILE, "some.user")) + listOf(
        post("AAAAA", file("1.jpg")),
        post("BBBBB", file("2.jpg"), file("3.mp4", true), file("4.jpg")),
        post("CCCCC", file("5.jpg", url = null), complete = false),
    )

    @Test
    fun `parses a part and keeps item numbers when more posts come`() {
        val part = InstagramList.parse(
            """"{\"href\":\"$ig/some.user/\",\"posts\":[{\"k\":\"DDDDD\",\"code\":\"DDDDD\",\"src\":\"\",\"user\":\"some.user\",\"cap\":\"\",\"full\":true,
                \"files\":[{\"u\":\"\",\"t\":\"https://cdn/t.jpg\",\"vid\":true,\"w\":1,\"h\":2}]},{\"k\":\"X\",\"files\":[]}],\"left\":3,\"next\":null,\"seen\":9,\"bottom\":true,\"status\":0,\"message\":\"\"}"""".replace("\n", ""),
        )!!
        assertEquals(listOf(3, 9), listOf(part.left, part.seen))
        assertNull(part.hasNext)
        assertEquals(1, part.posts.size)
        val more = profile + (part.posts + profile.posts)
        assertEquals(profile.listing().items, more.listing().items.dropLast(1))
        assertEquals(MediaKind.VIDEO, more.listing().items.last().kind)
        assertNull(InstagramList.parse("null"))
    }

    @Test
    fun `one download per post, photos straight from their address`() {
        val picks = profile.picks(setOf(1, 2, 3, 4, 5), DownloadOptions())
        assertEquals(listOf("$ig/p/AAAAA/", "$ig/p/BBBBB/", "$ig/p/CCCCC/"), picks.map { it.url })
        assertEquals(listOf("some.user AAAAA"), picks[0].options.pageMedia.map { it.title })
        assertNull(picks[0].options.itemsEngine)
        assertTrue(picks[0].options.useArchive)
        // A video, and a post the page did not show in full, are opened.
        assertTrue(picks[1].options.pageMedia.isEmpty() && picks[2].options.pageMedia.isEmpty())
    }

    @Test
    fun `part of a post stays part of a post`() {
        val pick = profile.picks(setOf(2, 4), DownloadOptions()).single()
        assertEquals("1,3", pick.options.playlistItems)
        assertEquals(EngineType.INSTAGRAM, pick.options.itemsEngine)
        assertFalse(pick.options.useArchive)
        assertEquals(listOf("some.user BBBBB 1", "some.user BBBBB 3"), pick.options.pageMedia.map { it.title })
        assertTrue(profile.picks(emptySet(), DownloadOptions()).isEmpty())
    }

    @Test
    fun `a story is one download, videos included`() {
        val url = "$ig/stories/some.user/"
        val story = ListedProfile(url, Page(Kind.STORY, "some.user")) + listOf(
            ListedPost("s1", "", "some.user", "", true, listOf(file("1.jpg"))),
            ListedPost("s2", "", "some.user", "", true, listOf(file("2.mp4", true))),
        )
        val pick = story.picks(setOf(1, 2), DownloadOptions()).single()
        assertEquals(url, pick.url)
        assertEquals(listOf("some.user 1", "some.user 2"), pick.options.pageMedia.map { it.title })
        assertEquals(EngineType.INSTAGRAM, pick.options.itemsEngine)
    }

    @Test
    fun `Threads videos need no second look`() {
        val threads = ListedProfile("$th/@some.user", Page(Kind.THREADS, "some.user")) + listOf(post("AAAAA", file("1.mp4", true)))
        val pick = threads.picks(setOf(1), DownloadOptions()).single()
        assertEquals("$th/@some.user/post/AAAAA", pick.url)
        assertEquals(1, pick.options.pageMedia.size)
    }

    @Test
    fun `a list only reports real refusals`() {
        val raw = InstagramPageRaw(null, 0, sessionAlive = true, finalUrl = "$ig/some.user/")
        assertNull(InstagramPage.refusal(raw, null))
        assertEquals(FailureReason.ACCOUNT_CHECK, InstagramPage.refusal(raw.copy(finalUrl = "$ig/challenge/x/"), null)?.reason)
        assertEquals(FailureReason.COOKIE_EXPIRED, InstagramPage.refusal(raw.copy(sessionAlive = false), null)?.reason)
    }
}
