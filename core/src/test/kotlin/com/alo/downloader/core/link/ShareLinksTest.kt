package com.alo.downloader.core.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareLinksTest {
    private val share = "https://www.facebook.com/share/r/1AbCdEfGh/"
    private val reel = "https://www.facebook.com/reel/123456789/"

    @Test
    fun `knows share links of the Meta sites only`() {
        for (url in listOf(share, "https://www.threads.com/share/AbCdEfGh1", "https://www.instagram.com/share/p/BAbcdefg/")) assertTrue(url, ShareLinks.isShareLink(url))
        for (url in listOf(reel, "https://www.facebook.com/share/", "https://example.com/share/r/1/", "https://www.threads.com/@a/post/AbCdE1")) {
            assertFalse(url, ShareLinks.isShareLink(url))
        }
    }

    @Test
    fun `follows a redirect to the post, also through the login page`() {
        assertEquals("$reel?rdid=x", ShareLinks.target(share, "$reel?rdid=x"))
        assertEquals(reel, ShareLinks.target(share, "/reel/123456789/"))
        assertEquals(reel, ShareLinks.target(share, "https://www.facebook.com/login/?next=https%3A%2F%2Fwww.facebook.com%2Freel%2F123456789%2F&x=1"))
        assertEquals(
            "https://www.instagram.com/p/DSabcdef/",
            ShareLinks.target("https://www.instagram.com/share/p/BAbcdefg/", "https://www.instagram.com/accounts/login/?next=/p/DSabcdef/"),
        )
    }

    @Test
    fun `ignores other sites, plain http and the login page itself`() {
        for (to in listOf("https://evil.example/reel/1/", "http://www.facebook.com/reel/1/", "https://www.facebook.com/login/", "/", "https://www.facebook.com/login/?next=https%3A%2F%2Fevil.example%2F")) {
            assertNull(to, ShareLinks.target(share, to))
        }
    }
}
