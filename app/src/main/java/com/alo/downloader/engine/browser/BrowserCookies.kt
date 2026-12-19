package com.alo.downloader.engine.browser

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.ValueCallback
import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.cookie.CookieHandoff
import com.alo.downloader.core.cookie.NetscapeCookies
import com.alo.downloader.core.model.Platform
import com.alo.downloader.data.cookie.CookieRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * The login cookies handed to the background browser before each use.
 *
 * Main process ([collect]): every cookie saved in ALO (logins from the Accounts screen, "log in
 * to any website" and imported cookies), plus what the app's own login browser holds right now
 * for the page's site, so a login or refresh that was not saved yet still counts. The live
 * cookies win over saved ones with the same name.
 *
 * Browser process ([load]): clears its own cookie store and fills it with that copy, so logins
 * the user removed in ALO are gone there too.
 */
@Singleton
class BrowserCookies @Inject constructor(private val repository: CookieRepository) {

    /** cookies.txt text for the browser process; [pageUrl] picks the live cookies to add. */
    suspend fun collect(pageUrl: String?): String {
        val now = System.currentTimeMillis() / 1000
        val saved = withContext(Dispatchers.IO) {
            Platform.entries.flatMap { runCatching { repository.cookiesFor(it) }.getOrDefault(emptyList()) }
        }
        val live = withContext(Dispatchers.Main) { liveCookies(pageUrl, now) }
        return NetscapeCookies.serialize(NetscapeCookies.merge(saved, live))
    }

    private fun liveCookies(pageUrl: String?, now: Long): List<CookieEntry> {
        val host = pageUrl?.let { runCatching { Uri.parse(it).host }.getOrNull() }?.lowercase() ?: return emptyList()
        val bare = host.removePrefix("www.").removePrefix("m.")
        val manager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return emptyList()
        return listOf(host, bare, "www.$bare", "m.$bare").distinct().flatMap { h ->
            NetscapeCookies.fromHeader(runCatching { manager.getCookie("https://$h/") }.getOrNull(), h, now)
        }
    }

    companion object {
        /**
         * Browser process: replaces this process's cookies with [netscape]. When [clearFirst] is
         * false (another page is still open in this process) the copy is only added.
         */
        suspend fun load(netscape: String?, clearFirst: Boolean) = withContext(Dispatchers.Main) {
            val manager = CookieManager.getInstance()
            manager.setAcceptCookie(true)
            if (clearFirst) awaitCallback<Boolean> { manager.removeAllCookies(it) }
            val now = System.currentTimeMillis() / 1000
            for (c in CookieHandoff.toSetCookies(NetscapeCookies.parse(netscape.orEmpty()), now)) {
                awaitCallback<Boolean> { manager.setCookie(c.url, c.header, it) }
            }
            manager.flush()
        }

        private suspend fun <T> awaitCallback(start: (ValueCallback<T>) -> Unit) {
            suspendCancellableCoroutine { cont ->
                start(ValueCallback<T> { if (cont.isActive) cont.resume(Unit) })
            }
        }
    }
}
