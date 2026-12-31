package com.alo.downloader.host.browser

import com.alo.downloader.core.net.ProxyAddress
import com.alo.downloader.host.windows.askToClose
import com.alo.downloader.host.windows.bringToFront
import com.alo.downloader.host.windows.windowsOf
import com.sun.jna.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * A window of the installed browser, in ALO's own login profile, that ALO has no connection to:
 * nothing but the user acts in it. What the user logged in to is read after it closed.
 */
class PlainWindow private constructor(private val process: Process) {
    val open: Boolean get() = process.isAlive

    fun bringToFront() {
        windowsOf(process.pid()).firstOrNull()?.let(::bringToFront)
    }

    /** Closes it as the user would, so the browser writes its cookies to disk. */
    suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        val children = process.descendants().toList()
        if (Platform.isWindows()) windowsOf(process.pid()).forEach(::askToClose) else process.destroy()
        if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
        children.forEach { it.destroyForcibly() }
        Unit
    }

    companion object {
        suspend fun open(executable: File, profile: File, url: String, proxy: ProxyAddress? = null, extraArgs: List<String> = emptyList()): PlainWindow =
            withContext(Dispatchers.IO) {
                BrowserInstance.takeOver(profile)
                // Cancelled from here on, nobody would know the window.
                currentCoroutineContext().ensureActive()
                val args = listOf("--app=$url", "--window-size=${LoginWindow.WIDTH},${LoginWindow.HEIGHT}") + listOfNotNull(proxy?.browserRule()?.let { "--proxy-server=$it" })
                val process = ProcessBuilder(BrowserInstance.command(executable, profile) + args + extraArgs)
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
                BrowserInstance.record(process, profile)
                PlainWindow(process)
            }
    }
}
