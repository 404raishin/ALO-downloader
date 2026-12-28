package com.alo.downloader.core.instagram

import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.EngineRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstagramTest {
    private val ig = "https://www.instagram.com"

    @Test
    fun `finds the post code in every kind of post link`() {
        for (path in listOf("/p/DSabc_1-x/", "/reel/DSabc_1-x/?igsh=1", "/reels/DSabc_1-x/", "/tv/DSabc_1-x", "/some.user/p/DSabc_1-x/")) {
            assertEquals(path, "DSabc_1-x", InstagramLinks.shortcode(ig + path))
        }
    }

    @Test
    fun `profiles, stories and sounds are not posts, share links are`() {
        for (path in listOf("/some.user/", "/stories/some.user/123/", "/reels/audio/123456/", "/", "/some.user/reels/")) {
            assertFalse(path, InstagramLinks.isPost(ig + path))
        }
        assertTrue(InstagramLinks.isPost("$ig/share/p/BAbcdefg/"))
        assertNull(InstagramLinks.shortcode("$ig/share/p/BAbcdefg/"))
        assertTrue(InstagramLinks.isPost("https://www.threads.com/share/AbCdEfGh1"))
        assertNull(InstagramLinks.shortcode("https://www.threads.com/share/AbCdEfGh1"))
    }

    @Test
    fun `only posts are read in the browser first`() {
        assertEquals(EngineType.INSTAGRAM, EngineRouter.route("$ig/reel/DSabcdef/").first())
        assertFalse(EngineType.INSTAGRAM in EngineRouter.route("$ig/some.user/"))
        assertFalse(EngineType.INSTAGRAM in EngineRouter.route("https://x.com/a/status/1"))
    }

    private fun raw(script: String?, page: Int = 0, session: Boolean = true) = InstagramPageRaw(script, page, session)

    private fun reason(r: InstagramPageRaw) = (InstagramPage.read(r) as InstagramPageResult.Failed).reason

    @Test
    fun `reads a mixed carousel`() {
        val dash = """<MPD><Representation width=\"1080\" height=\"1920\"/><Representation height=\"640\"/></MPD>"""
        val script = """{"href":"$ig/p/CODE12/","item":{"code":"CODE12","user":"some.user","caption":"\nHello\nworld",
            "files":[{"i":"https://cdn/a.jpg","ih":1350},{"i":"https://cdn/t.jpg","v":"https://cdn/b.mp4","vh":1280,"d":"$dash"}]}}"""
        val post = (InstagramPage.read(raw(script)) as InstagramPageResult.Found).post
        assertEquals(listOf(false, true), post.files.map { it.isVideo })
        assertEquals("https://cdn/b.mp4", post.files[1].url)
        assertEquals(1920, post.files[1].dashHeight)
        assertEquals("some.user CODE12 2", post.fileTitle(1))
        assertEquals("some.user: Hello", post.title)
    }

    @Test
    fun `unwraps the string evaluateJavascript returns`() {
        val script = "\"{\\\"href\\\":\\\"$ig/p/A/\\\",\\\"item\\\":{\\\"code\\\":\\\"A\\\",\\\"files\\\":[{\\\"i\\\":\\\"https://cdn/a.jpg\\\"}]}}\""
        assertTrue(InstagramPage.read(raw(script)) is InstagramPageResult.Found)
    }

    @Test
    fun `says why a page gave nothing`() {
        fun at(path: String, more: String = "") = """{"href":"$ig$path","item":null$more}"""
        assertEquals(FailureReason.ACCOUNT_CHECK, reason(raw(at("/challenge/action/AX/"))))
        assertEquals(FailureReason.ACCOUNT_CHECK, reason(raw(at("/p/A/", ""","status":400,"message":"checkpoint_required""""))))
        assertEquals(FailureReason.COOKIE_EXPIRED, reason(raw(at("/"))))
        assertEquals(FailureReason.COOKIE_EXPIRED, reason(raw(at("/accounts/login/"))))
        assertEquals(FailureReason.COOKIE_EXPIRED, reason(raw(at("/p/A/"), session = false)))
        assertEquals(FailureReason.RATE_LIMITED, reason(raw(null, page = 429)))
        assertEquals(FailureReason.RATE_LIMITED, reason(raw(at("/p/A/", ""","status":400,"message":"feedback_required""""))))
        assertEquals(FailureReason.RATE_LIMITED, reason(raw(at("/p/A/"), page = 403)))
        assertEquals(FailureReason.COOKIE_EXPIRED, reason(raw(at("/p/A/", ""","status":401"""))))
        // The page moved on after the script last ran.
        assertEquals(FailureReason.ACCOUNT_CHECK, reason(raw(at("/p/A/")).copy(finalUrl = "$ig/challenge/")))
        assertEquals(FailureReason.NOT_FOUND, reason(raw(at("/p/A/", ""","status":404"""))))
        assertEquals(FailureReason.NO_MEDIA, reason(raw(at("/p/A/"))))
        assertEquals(FailureReason.NO_MEDIA, reason(raw("not json")))
    }

    @Test
    fun `no other engine asks Instagram again once it objects to the account`() {
        for (r in listOf(FailureReason.ACCOUNT_CHECK, FailureReason.COOKIE_EXPIRED, FailureReason.RATE_LIMITED)) {
            assertFalse(r.name, EngineRouter.shouldFallback(Platform.INSTAGRAM, r))
            assertTrue(r.name, EngineRouter.shouldFallback(Platform.X, r))
        }
        // Without a login another engine may still get a public post.
        assertTrue(EngineRouter.shouldFallback(Platform.INSTAGRAM, FailureReason.LOGIN_REQUIRED))
        assertTrue(EngineRouter.shouldFallback(Platform.INSTAGRAM, FailureReason.NO_MEDIA))
    }
}
