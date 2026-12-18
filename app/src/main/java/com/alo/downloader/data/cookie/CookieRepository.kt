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
)

/** Cookies saved for one website outside the built-in login list, grouped by site (example.com). */
data class SiteStatus(val site: String, val cookieCount: Int, val savedAt: Long?)

data class ImportResult(val total: Int, val perPlatform: Map<Platform, Int>)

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
            )
        }
        _sites.value = sitePlatforms
            .flatMap { p -> vault.get(p)?.let { stored -> stored.cookies.map { it to stored.savedAt } }.orEmpty() }
            .groupBy { SiteAddress.siteOf(it.first.domain) }
            .map { (site, entries) -> SiteStatus(site, entries.size, entries.maxOf { it.second }) }
            .sortedBy { it.site }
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
        ImportResult(parsed.size, groups.mapValues { it.value.size })
    }

    /**
     * Copies the cookies the built-in WebView holds for [platform] into the vault.
     * Returns true when an authentication cookie was found (i.e. the user is logged in).
     */
    suspend fun captureFromWebView(platform: Platform): Boolean = withContext(Dispatchers.Main) {
        val manager = CookieManager.getInstance()
        manager.flush()
        val now = System.currentTimeMillis() / 1000
        val captured = hostsFor(platform).flatMap { host ->
            NetscapeCookies.fromHeader(manager.getCookie("https://$host/"), host, now)
        }
        // The same cookie shows up for www. and the bare domain; keep one copy.
        val unique = NetscapeCookies.merge(emptyList(), captured)
        val loggedIn = NetscapeCookies.hasAuthCookie(platform, unique, now)
        if (unique.isNotEmpty()) {
            withContext(Dispatchers.IO) { vault.put(platform, unique, CookieSource.WEB_LOGIN) }
        }
        refreshStatus()
        loggedIn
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

    /** True when the WebView currently holds an auth cookie for [platform]. */
    fun webViewLoggedIn(platform: Platform): Boolean {
        val manager = CookieManager.getInstance()
        val now = System.currentTimeMillis() / 1000
        val cookies = hostsFor(platform).flatMap { NetscapeCookies.fromHeader(manager.getCookie("https://$it/"), it, now) }
        return platform.authCookies.isNotEmpty() && NetscapeCookies.hasAuthCookie(platform, cookies, now)
    }

    /** Forgets the stored cookies and logs the WebView out of the platform. */
    suspend fun clear(platform: Platform) {
        withContext(Dispatchers.IO) { vault.clear(platform) }
        withContext(Dispatchers.Main) { expireWebViewCookies(hostsFor(platform)) }
        refreshStatus()
    }

    private suspend fun expireWebViewCookies(hosts: List<String>) {
        val manager = CookieManager.getInstance()
        for (host in hosts) {
            val header = manager.getCookie("https://$host/") ?: continue
            header.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.forEach { name ->
                listOf(host, ".${host.removePrefix("www.")}").forEach { domain ->
                    suspendCancellableCoroutine { cont ->
                        manager.setCookie("https://$host/", "$name=; Max-Age=0; Domain=$domain; Path=/") { cont.resume(Unit) }
                    }
                }
            }
        }
        manager.flush()
    }

    private fun hostsFor(platform: Platform): List<String> = platform.domains.flatMap { d ->
        if (d.count { it == '.' } >= 2) listOf(d) else listOf(d, "www.$d", "m.$d")
    }.distinct()
}
