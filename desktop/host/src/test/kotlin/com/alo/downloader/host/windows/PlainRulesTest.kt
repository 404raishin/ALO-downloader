package com.alo.downloader.host.windows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import java.io.File

class PlainRulesTest {
    @Test
    fun `only web addresses reach the browser`() {
        assertEquals("https://example.com/a?b=c&d=%22", Shell.webAddress(" https://example.com/a?b=c&d=%22 "))
        assertEquals("https://example.com/%E8%A7%86", Shell.webAddress("https://example.com/视"))
        for (bad in listOf("file:///C:/Windows/System32/calc.exe", "calc.exe", "javascript:alert(1)", "ms-settings:", "https://", "https:calc", "\\\\server\\x", "", "http://a b/"))
            assertNull(bad, Shell.webAddress(bad))
    }

    @Test
    fun `finds the link among the start arguments`() {
        assertEquals("https://example.com/v", startLink(listOf("--hidden", "https://example.com/v")))
        assertNull(startLink(listOf("--hidden", "C:\\x.txt")))
    }

    @Test
    fun `reads Windows' numbers`() {
        assertEquals(0x0078D4, Look.rgb(0xffD47800.toInt()))
        assertFalse(Connection.isMetered(1))
        assertTrue(Connection.isMetered(2))
        assertTrue(Connection.isMetered(4 or 0x40000))
        assertFalse(Connection.isMetered(0x20000))
    }

    @Test
    fun `other systems get quiet defaults`() {
        assumeFalse(onWindows)
        assertEquals(Connection(online = true, metered = false), Connection.now())
        assertEquals(Look(dark = false, accent = null), Look.now())
        assertNull(SecretCipher.ofThisUser())
        assertFalse(Shell.open(File(".")))
        assertTrue(Folders.downloads().path.endsWith("Downloads"))
        KeepAwake.set(true)
    }
}
