package com.alo.downloader.engine.browser

import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.cookie.NetscapeCookies
import com.alo.downloader.core.model.Platform
import com.alo.downloader.data.cookie.CookieRepository
import com.alo.downloader.data.cookie.LoginBrowser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The login cookies handed to the background browser before each use: every cookie saved in ALO
 * (logins from the Accounts screen, "log in to any website" and imported cookies), plus what the
 * login browser holds right now for the page's site, so a login or refresh that was not saved yet
 * still counts. The live cookies win over saved ones with the same name.
 */
@Singleton
class BrowserCookies @Inject constructor(private val repository: CookieRepository, private val login: LoginBrowser) {

    /** [pageUrl] picks the live cookies to add. */
    suspend fun collect(pageUrl: String?): List<CookieEntry> {
        val saved = withContext(Dispatchers.IO) {
            Platform.entries.flatMap { runCatching { repository.cookiesFor(it) }.getOrDefault(emptyList()) }
        }
        val live = withContext(Dispatchers.Main) { runCatching { liveCookies(pageUrl) }.getOrDefault(emptyList()) }
        return NetscapeCookies.merge(saved, live)
    }

    private fun liveCookies(pageUrl: String?): List<CookieEntry> {
        val host = pageUrl?.toHttpUrlOrNull()?.host ?: return emptyList()
        val bare = host.removePrefix("www.").removePrefix("m.")
        return login.cookies(listOf(host, bare, "www.$bare", "m.$bare").distinct())
    }
}
