package com.alo.downloader.host

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Runs [drain] and stops it once [allowed] was false [STRIKES] times in a row; then the answer is
 * true, as when [drain] itself left links waiting. On the phone WorkManager does this.
 */
suspend fun drainWhileAllowed(allowed: suspend () -> Boolean, drain: suspend () -> Boolean): Boolean = coroutineScope {
    val run = async { drain() }
    var stopped = false
    val watch = launch {
        var refused = 0
        while (refused < STRIKES) {
            delay(LOOK_MS)
            // A short hiccup is the engines' business: they try again by themselves.
            refused = if (allowed()) 0 else refused + 1
        }
        stopped = true
        run.cancel()
    }
    try {
        run.await()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        if (!stopped) throw e
        true
    } finally {
        watch.cancel()
    }
}

private const val LOOK_MS = 5_000L
private const val STRIKES = 3
