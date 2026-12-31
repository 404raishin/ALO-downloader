package com.alo.downloader.host.browser

import com.alo.downloader.host.browser.BrowserTestRule.Companion.until
import com.alo.downloader.host.windows.askToClose
import com.alo.downloader.host.windows.windowsOf
import com.sun.jna.Platform
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlainWindowTest {
    @get:Rule val computer = BrowserTestRule()

    private suspend fun open(): PlainWindow {
        computer.page("/login", "<title>Log in</title><script>fetch('/driven-' + navigator.webdriver)</script>", 200, "Set-Cookie" to "sid=1; Max-Age=600")
        val url = "${computer.site}/login"
        // Without a desktop Chromium has no app windows and takes the address by itself.
        val extra = BrowserTestRule.WINDOW_ARGS + if (Platform.isWindows()) emptyList() else listOf(url)
        val window = PlainWindow.open(computer.executable, computer.loginProfile, url, extraArgs = extra)
        until("page asked for", 40_000) { computer.asked.any { it.first.startsWith("/driven-") } }
        assertTrue(window.open)
        return window
    }

    private suspend fun savedCookies(): List<String> {
        val args = listOf("--headless=new") + BrowserTestRule.ARGS + "about:blank"
        val browser = BrowserInstance.start(computer.executable, computer.loginProfile, hidden = true, args)
        return browser.cookies().filter { it.domain == "127.0.0.1" }.map { "${it.name}=${it.value}" }.also { browser.stop() }
    }

    @Test
    fun theLoginIsThereAfterAloClosesTheWindow() = runBlocking {
        val window = open()
        window.close()
        assertFalse(window.open)
        assertEquals(listOf("sid=1"), savedCookies())
    }

    /** What the page sees, and the X of the window, need a real desktop. */
    @Test
    fun aPersonsBrowserThatEndsWithItsWindow() = runBlocking {
        assumeTrue(Platform.isWindows())
        val window = open()
        assertTrue(computer.asked.any { it.first == "/driven-false" }, "${computer.asked.map { it.first }}")
        window.bringToFront()
        // The process number is on file for the next start of ALO.
        val pid = java.io.File(computer.loginProfile, "alo-process.txt").readText().substringBefore(' ').toLong()
        windowsOf(pid).also { assertEquals(1, it.size) }.forEach(::askToClose)
        until("ended with its window", 20_000) { !window.open }
        assertEquals(listOf("sid=1"), savedCookies())
    }
}
