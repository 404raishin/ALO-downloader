package com.alo.downloader.core.cookie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CookieHandoffTest {
    private val now = 1_000_000L

    private fun cookie(
        name: String = "sessionid",
        value: String = "abc",
        domain: String = ".instagram.com",
        sub: Boolean = true,
        path: String = "/",
        secure: Boolean = true,
        expires: Long = now + 3600,
        httpOnly: Boolean = false,
    ) = CookieEntry(domain, sub, path, secure, expires, name, value, httpOnly)

    @Test
    fun domainCookieKeepsItsAttributes() {
        val set = CookieHandoff.toSetCookie(cookie(httpOnly = true), now)!!
        assertEquals("https://instagram.com/", set.url)
        assertEquals("sessionid=abc; Domain=.instagram.com; Path=/; Max-Age=3600; Secure; HttpOnly", set.header)
    }

    @Test
    fun hostOnlyCookieHasNoDomain() {
        val set = CookieHandoff.toSetCookie(cookie(domain = "www.example.com", sub = false, secure = false, path = "/app"), now)!!
        assertEquals("https://www.example.com/app", set.url)
        assertEquals("sessionid=abc; Path=/app; Max-Age=3600", set.header)
    }

    @Test
    fun sessionCookieHasNoMaxAge() {
        val set = CookieHandoff.toSetCookie(cookie(expires = 0), now)!!
        assertEquals("sessionid=abc; Domain=.instagram.com; Path=/; Secure", set.header)
    }

    @Test
    fun hostPrefixedCookieFollowsThePrefixRules() {
        val set = CookieHandoff.toSetCookie(cookie(name = "__Host-auth", secure = false, path = "/x"), now)!!
        assertEquals("https://instagram.com/", set.url)
        assertEquals("__Host-auth=abc; Path=/; Max-Age=3600; Secure", set.header)
    }

    @Test
    fun expiredOrBrokenCookiesAreSkipped() {
        assertNull(CookieHandoff.toSetCookie(cookie(expires = now - 1), now))
        assertNull(CookieHandoff.toSetCookie(cookie(domain = "."), now))
        assertNull(CookieHandoff.toSetCookie(cookie(name = "a;b"), now))
        assertNull(CookieHandoff.toSetCookie(cookie(value = "x;y"), now))
        assertNull(CookieHandoff.toSetCookie(cookie(value = "x\ny"), now))
    }

    @Test
    fun laterDuplicatesWin() {
        val list = CookieHandoff.toSetCookies(listOf(cookie(value = "old"), cookie(domain = "instagram.com", value = "new")), now)
        assertEquals(1, list.size)
        assertEquals(true, list[0].header.startsWith("sessionid=new;"))
    }
}
