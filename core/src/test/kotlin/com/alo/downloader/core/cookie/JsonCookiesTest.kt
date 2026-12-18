package com.alo.downloader.core.cookie

import com.alo.downloader.core.model.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonCookiesTest {
    @Test
    fun cookieEditorArray() {
        val text = """
            [
              {"domain": ".instagram.com", "expirationDate": 1798000000.123, "hostOnly": false, "httpOnly": true,
               "name": "sessionid", "path": "/", "sameSite": "lax", "secure": true, "session": false,
               "storeId": "0", "value": "abc%3A123"},
              {"domain": "www.instagram.com", "hostOnly": true, "httpOnly": false, "name": "ig_nrcb",
               "path": "/", "secure": true, "session": true, "value": "1"}
            ]
        """.trimIndent()
        val cookies = JsonCookies.parse(text)
        assertEquals(2, cookies.size)
        val session = cookies[0]
        assertEquals(".instagram.com", session.domain)
        assertTrue(session.includeSubdomains)
        assertTrue(session.httpOnly)
        assertTrue(session.secure)
        assertEquals(1798000000L, session.expiresAt)
        assertEquals("abc%3A123", session.value)
        val hostOnly = cookies[1]
        assertEquals("www.instagram.com", hostOnly.domain)
        assertFalse(hostOnly.includeSubdomains)
        assertEquals(0L, hostOnly.expiresAt)
    }

    @Test
    fun editThisCookieWithIds() {
        val text = """[{"domain":".x.com","expirationDate":1798000000,"hostOnly":false,"httpOnly":true,"name":"auth_token","path":"/","sameSite":"no_restriction","secure":true,"session":false,"storeId":"0","value":"t0k","id":1}]"""
        val c = JsonCookies.parse(text).single()
        assertEquals("auth_token", c.name)
        assertEquals(".x.com", c.domain)
    }

    @Test
    fun playwrightStorageStateAndMilliseconds() {
        val text = """
            {"cookies": [
              {"name": "c_user", "value": "42", "domain": ".facebook.com", "path": "/", "expires": 1798000000000, "httpOnly": false, "secure": true, "sameSite": "None"},
              {"name": "presence", "value": "x", "domain": "www.facebook.com", "path": "/", "expires": -1, "httpOnly": false, "secure": true}
            ], "origins": []}
        """.trimIndent()
        val cookies = JsonCookies.parse(text)
        assertEquals(1798000000L, cookies[0].expiresAt)
        assertTrue(cookies[0].includeSubdomains)
        assertEquals(0L, cookies[1].expiresAt)
        assertFalse(cookies[1].includeSubdomains)
    }

    @Test
    fun seleniumExpiry() {
        val c = JsonCookies.parse("""[{"name":"SID","value":"v","domain":".youtube.com","path":"/","expiry":1798000000,"secure":true}]""").single()
        assertEquals(1798000000L, c.expiresAt)
    }

    @Test
    fun cookieQuickManager() {
        val text = """[{"Host raw":"https://.tiktok.com/","Name raw":"sessionid","Path raw":"/","Content raw":"s1","Expires raw":"1798000000","Send for raw":"true","HTTP only raw":"true","This domain only raw":"false"}]"""
        val c = JsonCookies.parse(text).single()
        assertEquals(".tiktok.com", c.domain)
        assertEquals("sessionid", c.name)
        assertEquals("s1", c.value)
        assertEquals(1798000000L, c.expiresAt)
        assertTrue(c.httpOnly)
    }

    @Test
    fun picksTheReaderByContent() {
        val json = """  [{"domain":".instagram.com","name":"sessionid","value":"v","path":"/"}]"""
        val txt = "# Netscape HTTP Cookie File\n.instagram.com\tTRUE\t/\tTRUE\t1798000000\tsessionid\tv\n"
        assertEquals(CookieFiles.parse(json).single().name, CookieFiles.parse(txt).single().name)
    }

    @Test
    fun jsonCookiesSplitPerPlatformAndRoundTripToCookiesTxt() {
        val text = """[
            {"domain":".instagram.com","name":"sessionid","value":"a","path":"/","expirationDate":1798000000,"secure":true},
            {"domain":".x.com","name":"auth_token","value":"b","path":"/","expirationDate":1798000000,"secure":true}
        ]"""
        val cookies = CookieFiles.parse(text)
        val groups = NetscapeCookies.groupByPlatform(cookies)
        assertEquals(1, groups[Platform.INSTAGRAM]?.size)
        assertEquals(1, groups[Platform.X]?.size)
        assertEquals(cookies, NetscapeCookies.parse(NetscapeCookies.serialize(cookies)))
    }

    @Test
    fun rejectsJsonWithoutCookies() {
        assertThrows(IllegalArgumentException::class.java) { JsonCookies.parse("""{"hello": "world"}""") }
        assertThrows(IllegalArgumentException::class.java) { JsonCookies.parse("[{oops") }
    }
}
