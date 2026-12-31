package com.alo.downloader.data.cookie

import android.util.Log
import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.net.ProxyAddress
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.engine.browser.BrowserProcess
import com.alo.downloader.host.browser.BrowserException
import com.alo.downloader.host.browser.BrowserInstance
import com.alo.downloader.host.browser.HiddenBrowser
import com.alo.downloader.host.browser.LoginWindow
import com.alo.downloader.host.browser.PlainWindow
import com.alo.downloader.host.browser.cookies
import com.alo.downloader.host.browser.removeCookies
import com.alo.downloader.platform.AppDirs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The browser window the user logs in with. It has a profile of its own on disk; [cookies] is a
 * copy of what that held at the last [sync].
 */
@Singleton
class DesktopLoginBrowser(
    private val profile: File,
    private val hiddenProfile: File,
    private val extraArgs: List<String> = emptyList(),
    private val executable: () -> File?,
    private val proxy: suspend () -> String?,
) : LoginBrowser {
    @Inject
    constructor(dirs: AppDirs, settings: SettingsRepository) : this(
        BrowserProcess.loginProfile(dirs),
        BrowserProcess.hiddenProfile(dirs),
        executable = BrowserProcess::executable,
        proxy = { settings.current().activeProxy },
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One browser at a time can use the profile. */
    private val lock = Mutex()
    @Volatile private var window: LoginWindow? = null

    @Volatile private var plain: PlainWindow? = null

    /** Whether [held] is what the profile has; only a window changes that. */
    @Volatile private var read = false

    val current: LoginWindow? get() = window

    @Volatile private var held: List<CookieEntry> = emptyList()

    /** Opens a new login window, in place of an older one. */
    suspend fun open(): LoginWindow = lock.withLock {
        closeNow()
        val found = executable() ?: throw BrowserException(HiddenBrowser.NOT_FOUND)
        LoginWindow.open(found, profile, ProxyAddress.parse(proxy()), extraArgs).also {
            window = it
            held = it.browser.cookies()
        }
    }

    /** Opens [url] in a window ALO has no connection to, in place of an older one. [syncClosed] reads it later. */
    suspend fun openPlain(url: String): PlainWindow {
        // What it holds already, to tell a new login from an old one.
        syncClosed()
        return lock.withLock {
            val found = executable() ?: throw BrowserException(HiddenBrowser.NOT_FOUND)
            PlainWindow.open(found, profile, url, ProxyAddress.parse(proxy()), extraArgs).also { plain = it }
        }
    }

    /** A proxy that wants a login: only a watched window can give it. */
    suspend fun proxyWantsLogin(): Boolean = ProxyAddress.parse(proxy())?.username != null

    override suspend fun sync() {
        if (!read && window == null && plain == null) syncClosed()
        val open = window?.takeIf { it.open } ?: return
        try {
            held = open.browser.cookies()
        } catch (e: BrowserException) {
            Log.w(TAG, "login window went away: ${e.message}")
        }
    }

    /** After the user closed the window: what it held in the end, also from its last seconds. */
    suspend fun syncClosed() = lock.withLock {
        closeNow()
        try {
            val saved = withoutWindow { it.cookies() }
            read = true
            if (saved == null) return@withLock
            // Cookies without an end date are gone from the disk, but the site would still take them.
            held = (held.filter { it.expiresAt == 0L } + saved).associateBy { Triple(it.domain, it.path, it.name) }.values.toList()
        } catch (e: BrowserException) {
            Log.w(TAG, "could not read the closed window's cookies: ${e.message}")
        }
    }

    val isOpen: Boolean get() = window?.open == true || plain?.open == true

    suspend fun bringToFront() {
        plain?.bringToFront()
        window?.bringToFront()
    }

    suspend fun close() = lock.withLock { closeNow() }

    /** For a caller that ends right now. Not a window that has taken [opened]'s place since. */
    fun closeLater(opened: Any) {
        scope.launch { lock.withLock { if (opened === window || opened === plain) closeNow() } }
    }

    private suspend fun closeNow() {
        plain?.close()
        plain = null
        window?.also { window = null }?.close()
    }

    override fun cookies(hosts: Collection<String>): List<CookieEntry> = held.filter { c -> hosts.any { c.fits(it) } }

    override fun cookieHeader(url: String): String? {
        val target = url.toHttpUrlOrNull() ?: return null
        val now = System.currentTimeMillis() / 1000
        return held.filter { c ->
            c.fits(target.host) && !c.isExpired(now) && (target.isHttps || !c.secure) &&
                (target.encodedPath == c.path || target.encodedPath.startsWith(c.path.removeSuffix("/") + "/"))
        }.joinToString("; ") { "${it.name}=${it.value}" }.ifEmpty { null }
    }

    override suspend fun forget(hosts: Collection<String>) {
        lock.withLock {
            // Also what only a part of the site has, like api.example.com.
            val gone = { c: CookieEntry -> hosts.any { c.fits(it) || c.domain.endsWith(".$it") } }
            held = held.filterNot(gone)
            try {
                val open = window?.takeIf { it.open }?.browser
                if (open != null) open.removeCookies(gone) else withoutWindow { it.removeCookies(gone) }
            } catch (e: BrowserException) {
                Log.w(TAG, "could not log out of $hosts: ${e.message}")
            }
        }
    }

    /** Runs [work] on the login profile without showing a window; null when there never was a login. */
    private suspend fun <T> withoutWindow(work: suspend (BrowserInstance) -> T): T? {
        if (!profile.isDirectory) return null
        val found = executable() ?: return null
        val browser = BrowserInstance.start(found, profile, hidden = true, listOf("--headless=new") + extraArgs + "about:blank")
        return try {
            work(browser)
        } finally {
            browser.stop()
        }
    }

    override fun userAgent(): String = listOf(hiddenProfile, profile).firstNotNullOfOrNull(BrowserInstance::userAgent)
        ?: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    /** Whether the browser would send this cookie to [host]. */
    private fun CookieEntry.fits(host: String): Boolean {
        val own = domain.removePrefix(".")
        return host == own || includeSubdomains && host.endsWith(".$own")
    }

    private companion object {
        const val TAG = "LoginBrowser"
    }
}
