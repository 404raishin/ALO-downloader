package com.alo.downloader.engine.browser

import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.net.ProxyAddress
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.host.browser.BrowserException
import com.alo.downloader.host.browser.BrowserPage
import com.alo.downloader.host.browser.HiddenBrowser
import com.alo.downloader.host.browser.PageOptions
import com.alo.downloader.platform.AppDirs
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** The app's side of the hidden browser: brings the user's logins and proxy to each use. */
@Singleton
class BackgroundBrowser(
    private val hidden: HiddenBrowser,
    private val cookies: suspend (String?) -> List<CookieEntry>,
    private val proxy: suspend () -> String?,
) {
    @Inject
    constructor(dirs: AppDirs, cookies: BrowserCookies, settings: SettingsRepository) : this(
        HiddenBrowser(File(dirs.data, "browser/hidden"), find = BrowserProcess::executable),
        cookies::collect,
        { settings.current().activeProxy },
    )

    /**
     * [cookiePageUrl] is the page whose live login cookies are added to the saved ones. Starting
     * the browser gets [START_MARGIN_MS] on top of [timeoutMs]. Throws [BackgroundBrowserException]
     * when there is no browser, or it stops or does not answer in time.
     */
    suspend fun <T : Any> use(cookiePageUrl: String?, timeoutMs: Long, work: suspend (HiddenBrowser.Use) -> T): T = try {
        withTimeoutOrNull(timeoutMs + START_MARGIN_MS) {
            hidden.use(runCatching { cookies(cookiePageUrl) }.getOrDefault(emptyList()), ProxyAddress.parse(proxy()), work)
        } ?: throw BackgroundBrowserException("background browser did not answer in time")
    } catch (e: BrowserException) {
        throw BackgroundBrowserException(e.message ?: "error")
    }

    suspend fun stop() = hidden.stop()

    private companion object {
        const val START_MARGIN_MS = 30_000L
    }
}

fun HiddenBrowser.Use.pages() = HiddenPages { spec ->
    BrowserHiddenPage(
        browser.newPage(
            PageOptions(
                width = spec.width,
                height = spec.height,
                images = spec.pictures,
                proxyLogin = proxyLogin,
                allowNavigation = spec.sites::allows,
                onRequest = spec.onRequest,
            ),
        ),
    )
}

private class BrowserHiddenPage(private val page: BrowserPage) : HiddenPage {
    override val gone get() = page.gone
    override val loaded get() = page.loaded
    override fun open(url: String, html: String?, referer: String?) = page.open(url, html, referer)
    override fun run(script: String) = page.run(script)
    override suspend fun evaluate(script: String) = page.evaluate(script)
    override suspend fun title() = page.title()
    override fun close() = page.close()
}
