package com.alo.downloader.browser

import com.alo.downloader.data.cookie.DesktopLoginBrowser
import com.alo.downloader.host.browser.BrowserTestRule
import com.alo.downloader.host.browser.BrowserTestRule.Companion.testCookies
import com.alo.downloader.host.browser.BrowserTestRule.Companion.until
import com.alo.downloader.host.browser.LoginWindow
import com.alo.downloader.host.browser.addCookies
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopLoginBrowserTest {
    @get:Rule val computer = BrowserTestRule()

    private fun browser() = DesktopLoginBrowser(computer.loginProfile, computer.profile, BrowserTestRule.WINDOW_ARGS, { computer.executable }, { null })

    @Test
    fun aLoginIsSeenKeptAndForgotten() = runBlocking {
        val login = browser()
        assertTrue(login.userAgent().startsWith("Mozilla/5.0"))
        // Nothing to forget, so no browser starts for it.
        login.forget(listOf("example.com"))
        assertFalse(computer.loginProfile.exists())

        val window = login.open()
        assertEquals(emptyList(), login.cookies(listOf("example.com", "www.example.com")))
        window.browser.addCookies(
            listOf(
                BrowserTestRule.cookie(".example.com", "sessionid", "1", httpOnly = true),
                BrowserTestRule.cookie(".example.com", "session", "2", expiresIn = 0),
                BrowserTestRule.cookie("api.example.com", "part", "3"),
                BrowserTestRule.cookie(".other.example", "other", "4"),
            ),
        )
        login.sync()
        assertEquals(setOf("sessionid", "session"), login.cookies(listOf("example.com")).map { it.name }.toSet())
        assertEquals(setOf("sessionid=1", "session=2", "part=3"), login.cookieHeader("https://api.example.com/x")!!.split("; ").toSet())
        assertNull(login.cookieHeader("http://example.com/"))
        assertFalse("Headless" in login.userAgent() && com.sun.jna.Platform.isWindows())

        // Signed in during the last moment, then closed.
        window.browser.addCookies(listOf(BrowserTestRule.cookie(".example.com", "late", "5")))
        closeByUser(window)
        login.syncClosed()
        assertEquals(setOf("sessionid", "session", "late"), login.cookies(listOf("example.com")).map { it.name }.toSet())

        login.forget(listOf("example.com"))
        assertEquals(emptyList(), login.cookies(listOf("api.example.com")))
        val again = browser().open()
        assertEquals(listOf("other"), again.browser.testCookies().map { it.name })
        again.close()
    }

    private suspend fun closeByUser(window: LoginWindow) {
        window.browser.pages.value.keys.forEach { window.browser.closePage(it) }
        until("closed") { !window.open }
    }
}
