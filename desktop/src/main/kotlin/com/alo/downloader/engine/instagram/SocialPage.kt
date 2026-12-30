package com.alo.downloader.engine.instagram

import com.alo.downloader.core.instagram.InstagramPageRaw
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.PlatformResolver
import com.alo.downloader.host.browser.BrowserPage
import com.alo.downloader.host.browser.HiddenBrowser
import com.alo.downloader.host.browser.LoginWindow
import com.alo.downloader.host.browser.PageOptions
import com.alo.downloader.host.browser.cookies
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A hidden page on one Instagram or Threads address, in the same browser as the login window and
 * with the user's session. It stays on the site and never fills in or taps anything. [close] when done.
 */
class SocialPage(private val use: HiddenBrowser.Use, private val url: String) {
    private val site = PlatformResolver.resolve(url).takeIf { it == Platform.THREADS } ?: Platform.INSTAGRAM
    private var page: BrowserPage? = null
    private var fixture = false
    private var hadLogin = false

    val rendererGone: Boolean get() = page?.gone == true

    /** HTTP status of the page itself when it was an error, else 0. */
    val pageStatus: Int get() = page?.errorStatus ?: 0

    val currentUrl: String? get() = page?.takeIf { !it.gone }?.url

    /** [html] replaces the page (tests). The browser draws every page, so [onScreen] needs nothing here. */
    suspend fun open(html: String?, @Suppress("UNUSED_PARAMETER") onScreen: Boolean) {
        hadLogin = hasSession()
        fixture = html != null
        val options = PageOptions(
            width = LoginWindow.WIDTH,
            height = LoginWindow.HEIGHT,
            startScript = LIST_SCRIPT,
            proxyLogin = use.proxyLogin,
            // The pages also try to open the app.
            allowNavigation = { target -> target.toHttpUrlOrNull()?.let { PlatformResolver.fromHost(it.host) } == site },
        )
        page = use.browser.newPage(options).also { it.open(url, html) }
    }

    suspend fun evaluate(script: String): String? = page?.evaluate(script)

    suspend fun raw(script: String?) = InstagramPageRaw(
        script = script,
        pageStatus = pageStatus,
        sessionAlive = fixture || !hadLogin || hasSession(),
        finalUrl = currentUrl,
        hadLogin = fixture || hadLogin,
    )

    fun close() {
        page?.close()
    }

    private suspend fun hasSession(): Boolean {
        val domain = if (site == Platform.THREADS) "threads.com" else "instagram.com"
        return use.browser.cookies().any { it.name == "sessionid" && it.value.isNotBlank() && it.domain.removePrefix(".").removePrefix("www.") == domain }
    }

    private companion object {
        val LIST_SCRIPT: String = checkNotNull(SocialPage::class.java.getResource("/page/profile-list.js")).readText()
    }
}
