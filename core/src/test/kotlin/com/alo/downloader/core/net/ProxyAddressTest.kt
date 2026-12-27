package com.alo.downloader.core.net

import com.alo.downloader.core.net.ProxyAddress.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProxyAddressTest {
    @Test
    fun `reads plain addresses and fills in the port ALO assumes`() {
        assertEquals(ProxyAddress(Type.HTTP, "proxy.example", 3128), ProxyAddress.parse(" http://proxy.example:3128/ "))
        assertEquals(ProxyAddress(Type.HTTPS, "proxy.example", 8080), ProxyAddress.parse("HTTPS://proxy.example"))
        assertEquals(ProxyAddress(Type.SOCKS5, "127.0.0.1", 1080), ProxyAddress.parse("socks5h://127.0.0.1"))
        assertEquals(ProxyAddress(Type.SOCKS4, "h", 9), ProxyAddress.parse("socks4a://h:9"))
        assertEquals(ProxyAddress(Type.SOCKS5, "::1", 1081), ProxyAddress.parse("socks5://[::1]:1081"))
    }

    @Test
    fun `reads user and password, also escaped or with special characters`() {
        assertEquals(ProxyAddress(Type.HTTP, "h", 1, "me", "pw"), ProxyAddress.parse("http://me:pw@h:1"))
        assertEquals(ProxyAddress(Type.HTTP, "h", 1, "me@corp", "a+b c"), ProxyAddress.parse("http://me%40corp:a+b%20c@h:1"))
        assertEquals(ProxyAddress(Type.SOCKS5, "h", 1, "me", "p@s:s%"), ProxyAddress.parse("socks5://me:p@s:s%@h:1"))
        assertEquals(ProxyAddress(Type.HTTP, "h", 1, "me", ""), ProxyAddress.parse("http://me@h:1"))
    }

    @Test
    fun `an address it cannot read is no proxy`() {
        listOf(null, "", "  ", "proxy.example:80", "ftp://h:1", "http://", "http://h:0", "http://h:70000", "http://h:abc", "http://a b:1")
            .forEach { assertNull(it, ProxyAddress.parse(it)) }
    }

    @Test
    fun `web views get the address only when it needs no login`() {
        assertEquals("http://h:3128", ProxyAddress.parse("http://h:3128")?.webViewRule)
        assertEquals("socks5://[::1]:1080", ProxyAddress.parse("socks5h://[::1]")?.webViewRule)
        assertNull(ProxyAddress.parse("http://me:pw@h:3128")?.webViewRule)
    }
}
