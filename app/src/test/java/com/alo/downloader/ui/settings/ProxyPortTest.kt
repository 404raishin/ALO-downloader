package com.alo.downloader.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class ProxyPortTest {
    @Test
    fun `an address without a port gets its type's usual one`() {
        assertEquals("socks5://127.0.0.1:1080", withDefaultPort("socks5://127.0.0.1"))
        assertEquals("http://proxy.example:8080", withDefaultPort(" http://proxy.example "))
        assertEquals("https://me:pw@proxy.example:8080/", withDefaultPort("https://me:pw@proxy.example/"))
        assertEquals("socks5h://[::1]:1080", withDefaultPort("socks5h://[::1]"))
    }

    @Test
    fun `an address with a port stays as typed`() {
        listOf("socks5://127.0.0.1:9050", "http://me:pw@proxy.example:3128", "http://[::1]:3128/", "").forEach {
            assertEquals(it, withDefaultPort(it))
        }
    }
}
