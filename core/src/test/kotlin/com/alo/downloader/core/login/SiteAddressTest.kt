package com.alo.downloader.core.login

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteAddressTest {
    @Test
    fun normalizesWhatTheUserTypes() {
        assertEquals("https://example.com", SiteAddress.normalize(" example.com "))
        assertEquals("https://example.com/login?next=1", SiteAddress.normalize("https://example.com/login?next=1"))
        assertEquals("http://example.com", SiteAddress.normalize("http://example.com"))
        assertNull(SiteAddress.normalize(""))
        assertNull(SiteAddress.normalize("not a site"))
        assertNull(SiteAddress.normalize("localhost"))
        assertNull(SiteAddress.normalize("javascript://alert(1)"))
        assertNull(SiteAddress.normalize("file:///sdcard/x.html"))
    }

    @Test
    fun groupsHostsBySite() {
        assertEquals("example.com", SiteAddress.siteOf("www.example.com"))
        assertEquals("facebook.com", SiteAddress.siteOf(".m.facebook.com"))
        assertEquals("bbc.co.uk", SiteAddress.siteOf("news.bbc.co.uk"))
        assertEquals("example.com.my", SiteAddress.siteOf("shop.example.com.my"))
        assertEquals("example.com", SiteAddress.siteOf("example.com"))
        assertEquals("hostOf", "example.com", SiteAddress.hostOf("https://Example.com/path"))
        assertTrue(SiteAddress.sameSite("accounts.example.com", "example.com"))
        assertFalse(SiteAddress.sameSite("login.example.net", "example.com"))
    }
}
