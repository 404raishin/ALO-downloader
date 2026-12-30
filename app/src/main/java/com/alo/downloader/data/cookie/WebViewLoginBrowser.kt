package com.alo.downloader.data.cookie

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.cookie.NetscapeCookies
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

@Singleton
class WebViewLoginBrowser @Inject constructor(@ApplicationContext private val context: Context) : LoginBrowser {
    // Not in a field: the background browser's process must not touch it before it has its own data folder.
    private val manager: CookieManager get() = CookieManager.getInstance()

    override suspend fun sync() = manager.flush()

    override fun cookies(hosts: Collection<String>): List<CookieEntry> {
        val now = System.currentTimeMillis() / 1000
        return hosts.flatMap { host -> NetscapeCookies.fromHeader(manager.getCookie("https://$host/"), host, now) }
    }

    override fun cookieHeader(url: String): String? =
        runCatching { manager.getCookie(url) }.getOrNull()?.takeIf { it.isNotBlank() }

    override suspend fun forget(hosts: Collection<String>) {
        for (host in hosts) {
            val header = manager.getCookie("https://$host/") ?: continue
            header.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.forEach { name ->
                // Host-only and "__Host-" cookies only match without a Domain, and "__Secure-" ones
                // are refused without Secure.
                listOf("", "; Domain=$host", "; Domain=.${host.removePrefix("www.")}").forEach { domain ->
                    suspendCancellableCoroutine { cont ->
                        manager.setCookie("https://$host/", "$name=; Max-Age=0; Path=/; Secure$domain") { cont.resume(Unit) }
                    }
                }
            }
        }
        manager.flush()
    }

    /** Without the "wv" marker (as `LoginWebView.configure` does). */
    override fun userAgent(): String = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull()
        ?.replace("; wv", "")?.replace(Regex("""Version/\d+\.\d+ """), "")
        ?: "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
}
