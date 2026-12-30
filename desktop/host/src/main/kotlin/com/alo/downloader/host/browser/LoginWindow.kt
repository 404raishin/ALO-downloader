package com.alo.downloader.host.browser

import com.alo.downloader.core.net.ProxyAddress
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * A window of the installed browser, in ALO's own login profile, in which the user logs in to a
 * site. ALO only watches where it goes; it never fills in or presses anything.
 */
class LoginWindow private constructor(val browser: BrowserInstance, val page: BrowserPage) {
    /** False once the user closed the window (and every other one it opened). */
    val open: Boolean get() = browser.alive && browser.pages.value.isNotEmpty()

    suspend fun bringToFront() {
        val pages = browser.pages.value
        (pages[page.targetId] ?: pages.values.firstOrNull())?.let { browser.bringToFront(it.targetId) }
    }

    suspend fun close() = browser.stop()

    companion object {
        const val WIDTH = 1000
        const val HEIGHT = 820
        private val ARGS = listOf("--app=about:blank", "--window-size=$WIDTH,$HEIGHT")

        suspend fun open(executable: File, profile: File, proxy: ProxyAddress? = null, extraArgs: List<String> = emptyList()): LoginWindow {
            val args = ARGS + listOfNotNull(proxy?.browserRule()?.let { "--proxy-server=$it" }) + extraArgs
            val browser = BrowserInstance.start(executable, profile, hidden = false, args)
            try {
                val options = PageOptions(WIDTH, HEIGHT, watchOnly = true, proxyLogin = proxy?.username?.let { it to proxy.password.orEmpty() })
                val first = withTimeoutOrNull(5_000) { browser.pages.first { it.isNotEmpty() } }?.keys?.first()
                val page = if (first == null) browser.newPage(options) else browser.attach(first, options)
                return LoginWindow(browser, page)
            } catch (e: Exception) {
                browser.stop()
                throw e
            }
        }
    }
}
