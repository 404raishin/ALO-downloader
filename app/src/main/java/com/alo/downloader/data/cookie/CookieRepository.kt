package com.alo.downloader.data.cookie

import android.webkit.CookieManager
import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.cookie.CookieFiles
import com.alo.downloader.core.cookie.NetscapeCookies
import com.alo.downloader.core.login.SiteAddress
import com.alo.downloader.core.model.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

data class AccountStatus(
    val platform: Platform,
    val cookieCount: Int,
    val loggedIn: Boolean,
    val savedAt: Long?,
    val source: CookieSource?,
    /** The site refused the saved login the last time it was used. */
    val expired: Boolean = false,
)

enum class CaptureResult {
    LOGGED_IN,
    /** Saved, but there is no login among them. */
    COOKIES_ONLY,
    /** The browser is logged out; the login saved earlier was left alone. */
    KEPT_SAVED_LOGIN,
    NOTHING,
}

/** Cookies saved for one website outside the built-in login list, grouped by site (example.com). */
data class SiteStatus(val site: String, val cookieCount: Int, val savedAt: Long?)

data class ImportResult(
    val total: Int,
    val perPlatform: Map<Platform, Int>,
    /** The websites the cookies are for, as in [SiteStatus.site]. */
    val sites: Set<String>,
)

@Singleton
class CookieRepository @Inject constructor(private val vault: CookieVault) {

    private val _accounts = MutableStateFlow<List<AccountStatus>>(emptyList())
    val accounts: StateFlow<List<AccountStatus>> = _accounts.asStateFlow()

    private val _sites = MutableStateFlow<List<SiteStatus>>(emptyList())
    val sites: StateFlow<List<SiteStatus>> = _sites.asStateFlow()

    val encryptionAvailable: Boolean get() = vault.isAvailable

    /**
     * Slots that hold cookies of "other websites": the generic slot and the platforms ALO
     * downloads from but has no built-in login for (DeviantArt, Imgur, ...). Downloads from
     * each use their own slot, as with imported cookies.
     */
    private val sitePlatforms: List<Platform>
        get() = Platform.entries.filter { !it.supportsWebLogin && it != Platform.TELEGRAM }

    suspend fun refreshStatus() = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis() / 1000
        _accounts.value = Platform.cookiePlatforms.map { p ->
            val stored = vault.get(p)
            AccountStatus(
                platform = p,
                cookieCount = stored?.cookies?.size ?: 0,
                loggedIn = stored != null && NetscapeCookies.hasAuthCookie(p, stored.cookies, now),
                savedAt = stored?.savedAt,
                source = stored?.source,
                expired = stored?.expired == true,
            )
        }
        _sites.value = sitePlatforms
            .flatMap { p -> vault.get(p)?.let { stored -> stored.cookies.map { it to stored.savedAt } }.orEmpty() }
            .groupBy { SiteAddress.siteOf(it.first.domain) }
            .map { (site, entries) -> SiteStatus(site, entries.size, entries.maxOf { it.second }) }
            .sortedBy { it.site }
    }

    suspend fun isLoggedIn(platform: Platform): Boolean = withContext(Dispatchers.IO) { hasSavedLogin(platform) }

    private fun hasSavedLogin(platform: Platform): Boolean =
        NetscapeCookies.hasAuthCookie(platform, cookiesFor(platform), System.currentTimeMillis() / 1000)

    fun isExpired(platform: Platform): Boolean = accounts.value.any { it.platform == platform && it.expired }

    /**
     * Called when a site refused the saved login, so Accounts stops calling it connected. A login
     * saved after [sentAt] is not the one the site refused.
     */
    suspend fun markExpired(platform: Platform, sentAt: Long = Long.MAX_VALUE) {
        withContext(Dispatchers.IO) {
            val stored = vault.get(platform)
            if (stored != null && stored.savedAt <= sentAt && hasSavedLogin(platform)) vault.markExpired(platform)
        }
        refreshStatus()
    }

    fun cookiesFor(platform: Platform): List<CookieEntry> {
        val now = System.currentTimeMillis() / 1000
        return vault.get(platform)?.cookies.orEmpty().filterNot { it.isExpired(now) }
    }

    /**
     * Writes a cookies.txt for one task. Generic links get the cookies imported for unknown
     * domains; known platforms get their own slot only.
     */
    suspend fun writeCookieFile(platform: Platform, dir: File): File? = withContext(Dispatchers.IO) {
        val cookies = cookiesFor(platform)
        if (cookies.isEmpty()) return@withContext null
        dir.mkdirs()
        File(dir, "cookies.txt").apply { writeText(NetscapeCookies.serialize(cookies)) }
    }

    /** Imports a cookies.txt (Netscape) or a JSON cookie export; the format is detected from the content. */
    suspend fun importCookies(text: String): ImportResult = withContext(Dispatchers.IO) {
        val parsed = CookieFiles.parse(text)
        val groups = NetscapeCookies.groupByPlatform(parsed)
        groups.forEach { (platform, cookies) ->
            val merged = NetscapeCookies.merge(vault.get(platform)?.cookies.orEmpty(), cookies)
            vault.put(platform, merged, CookieSource.IMPORT)
        }
        refreshStatus()
        ImportResult(parsed.size, groups.mapValues { it.value.size }, parsed.map { SiteAddress.siteOf(it.domain) }.toSet())
    }

    /**
     * Copies the cookies the built-in WebView holds for [platform] into the vault. Cookies of a
     * logged-out browser never replace a saved (for example imported) login.
     */
    suspend fun captureFromWebView(platform: Platform): CaptureResult = withContext(Dispatchers.Main) {
        CookieManager.getInstance().flush()
        val now = System.currentTimeMillis() / 1000
        // The same cookie shows up for www. and the bare domain; keep one copy.
        val captured = NetscapeCookies.merge(emptyList(), webViewCookies(platform, now))
        val loggedIn = NetscapeCookies.hasAuthCookie(platform, captured, now)
        val result = withContext(Dispatchers.IO) {
            when {
                captured.isEmpty() -> CaptureResult.NOTHING
                !loggedIn && hasSavedLogin(platform) -> CaptureResult.KEPT_SAVED_LOGIN
                else -> {
                    vault.put(platform, captured, CookieSource.WEB_LOGIN)
                    if (loggedIn) CaptureResult.LOGGED_IN else CaptureResult.COOKIES_ONLY
                }
            }
        }
        refreshStatus()
        result
    }

    private fun webViewCookies(platform: Platform, now: Long): List<CookieEntry> {
        val manager = CookieManager.getInstance()
        return hostsFor(platform).flatMap { host -> NetscapeCookies.fromHeader(manager.getCookie("https://$host/"), host, now) }
    }

    /**
     * Saves the cookies the built-in browser holds for [hosts] (the pages visited while logging
     * in to a website of the user's choice). Each cookie goes to the slot of the platform its
     * domain belongs to, the generic slot for unknown sites. Returns how many were saved.
     */
    suspend fun captureSite(hosts: Collection<String>): Int = withContext(Dispatchers.Main) {
        val manager = CookieManager.getInstance()
        manager.flush()
        val now = System.currentTimeMillis() / 1000
        val captured = hosts.distinct().flatMap { host ->
            NetscapeCookies.fromHeader(manager.getCookie("https://$host/"), host, now)
        }
        val unique = NetscapeCookies.merge(emptyList(), captured)
        if (unique.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                NetscapeCookies.groupByPlatform(unique).forEach { (platform, cookies) ->
                    vault.put(platform, NetscapeCookies.merge(vault.get(platform)?.cookies.orEmpty(), cookies), CookieSource.WEB_LOGIN)
                }
            }
        }
        refreshStatus()
        unique.size
    }

    /** Forgets the saved cookies of one website ([site] as in [SiteStatus]) and logs the browser out of it. */
    suspend fun clearSite(site: String) {
        val hosts = withContext(Dispatchers.IO) {
            sitePlatforms.flatMap { platform ->
                val stored = vault.get(platform) ?: return@flatMap emptyList()
                val (removed, kept) = stored.cookies.partition { SiteAddress.siteOf(it.domain) == site }
                if (removed.isEmpty()) return@flatMap emptyList()
                if (kept.isEmpty()) vault.clear(platform) else vault.put(platform, kept, stored.source)
                removed.map { it.domain.trimStart('.') }
            }
        }
        withContext(Dispatchers.Main) {
            expireWebViewCookies((hosts + site + "www.$site").distinct())
        }
        refreshStatus()
    }

    /** The values of the auth cookies the WebView holds for [platform]; empty when logged out. */
    fun webViewLogin(platform: Platform): Set<String> =
        webViewCookies(platform, System.currentTimeMillis() / 1000)
            .filter { NetscapeCookies.isAuthCookie(platform, it) }
            .map { "${it.name}=${it.value}" }.toSet()

    /** Forgets the stored cookies and logs the WebView out of the platform. */
    suspend fun clear(platform: Platform) {
        withContext(Dispatchers.IO) { vault.clear(platform) }
        withContext(Dispatchers.Main) { expireWebViewCookies(hostsFor(platform) + if (platform == Platform.YOUTUBE) GOOGLE_HOSTS else emptyList()) }
        refreshStatus()
    }

    private suspend fun expireWebViewCookies(hosts: List<String>) {
        val manager = CookieManager.getInstance()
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

    private fun hostsFor(platform: Platform): List<String> = platform.domains.flatMap { d ->
        if (d.count { it == '.' } >= 2) listOf(d) else listOf(d, "www.$d", "m.$d")
    }.distinct()

    private companion object {
        /** YouTube's login is a Google login. */
        val GOOGLE_HOSTS = listOf("google.com", "www.google.com", "accounts.google.com")
    }
}
