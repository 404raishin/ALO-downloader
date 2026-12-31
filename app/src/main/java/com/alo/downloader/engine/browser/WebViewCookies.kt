package com.alo.downloader.engine.browser

import android.webkit.CookieManager
import android.webkit.ValueCallback
import com.alo.downloader.core.cookie.CookieHandoff
import com.alo.downloader.core.cookie.NetscapeCookies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** The browser process's side of [BrowserCookies]. */
object WebViewCookies {
    /**
     * Replaces this process's cookies with [netscape], so logins the user removed in ALO are gone
     * here too. When [clearFirst] is false (another page is still open in this process) the copy
     * is only added.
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
