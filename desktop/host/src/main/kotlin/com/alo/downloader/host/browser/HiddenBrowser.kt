package com.alo.downloader.host.browser

import com.alo.downloader.core.cookie.CookieEntry
import com.alo.downloader.core.net.ProxyAddress
import com.alo.downloader.host.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Counters only change under [HiddenBrowser]'s lock. */
internal class RunningBrowser(val browser: BrowserInstance, val proxy: String?) {
    var uses = 0
    var pagesKept = 0
}

/** ALO's browser without a window: started when needed, stopped after [idleMs] without use. */
class HiddenBrowser(
    private val profile: File,
    private val idleMs: Long = 30_000,
    private val extraArgs: List<String> = emptyList(),
    private val find: () -> File? = BrowserFinder::find,
) {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running: RunningBrowser? = null
    private var idle: Job? = null

    /**
     * Runs [work] in the browser, which then holds exactly [cookies] of the user's logins. While
     * another use is going on they are only added, and while a page is kept ([Use.keepPage]) it
     * has newer ones already.
     */
    suspend fun <T> use(cookies: List<CookieEntry>, proxy: ProxyAddress? = null, work: suspend (Use) -> T): T {
        var mine: RunningBrowser? = null
        try {
            val running = lock.withLock {
                ensure(proxy?.browserRule()).also {
                    mine = it
                    it.uses++
                    if (it.pagesKept == 0) {
                        if (it.uses == 1) it.browser.clearCookies()
                        it.browser.addCookies(cookies)
                    }
                }
            }
            val result = work(Use(running, proxy))
            if (!running.browser.alive) throw BrowserException("the browser went away")
            return result
        } finally {
            mine?.let { release { it.uses-- } }
        }
    }

    inner class Use internal constructor(private val running: RunningBrowser, proxy: ProxyAddress?) {
        val browser: BrowserInstance get() = running.browser

        /** For [PageOptions.proxyLogin]. */
        val proxyLogin: Pair<String, String>? = proxy?.username?.let { it to proxy.password.orEmpty() }

        /** Keeps the browser, and with it an open page, running between uses until the result is closed. */
        suspend fun keepPage(): Closeable {
            val open = AtomicBoolean(true)
            lock.withLock { running.pagesKept++ }
            return Closeable { if (open.compareAndSet(true, false)) scope.launch { release { running.pagesKept-- } } }
        }
    }

    suspend fun stop() = lock.withLock { stopNow() }

    private suspend fun ensure(proxy: String?): RunningBrowser {
        running?.takeIf { it.browser.alive && it.proxy == proxy }?.let { return it }
        // Also when only the proxy changed: pages must not go on through the old one.
        stopNow()
        val executable = find() ?: throw BrowserException(NOT_FOUND)
        val args = HIDDEN_ARGS + listOfNotNull(proxy?.let { "--proxy-server=$it" }) + extraArgs + "about:blank"
        return RunningBrowser(BrowserInstance.start(executable, profile, hidden = true, args), proxy).also { running = it }
    }

    private suspend fun release(change: () -> Unit) = withContext(NonCancellable) {
        lock.withLock {
            change()
            idle?.cancel()
            idle = scope.launch {
                delay(idleMs)
                lock.withLock { if (running?.let { it.uses == 0 && it.pagesKept == 0 } == true) stopNow() }
            }
        }
    }

    private suspend fun stopNow() {
        val old = running ?: return
        running = null
        // A login the user removes from ALO must not live on in this profile.
        runCatching { old.browser.clearCookies() }
        old.browser.stop()
        AppLog.write('I', "HiddenBrowser", "stopped")
    }

    companion object {
        const val NOT_FOUND = "neither Microsoft Edge nor Google Chrome is installed"

        private val HIDDEN_ARGS = listOf(
            "--headless=new",
            "--mute-audio",
            "--autoplay-policy=no-user-gesture-required",
            "--disable-component-extensions-with-background-pages",
            "--disable-component-update",
            "--disable-sync",
        )
    }
}

/** Chromium wants the address without the login, which it asks for later. It cannot sign in to a SOCKS proxy: then pages load directly, as on the phone. */
fun ProxyAddress.browserRule(): String? = if (type.isSocks) webViewRule else copy(username = null, password = null).webViewRule
