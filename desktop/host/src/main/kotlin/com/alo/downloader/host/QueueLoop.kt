package com.alo.downloader.host

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the download queue going while ALO is open; Android's WorkManager does this on the phone.
 * What waits for a start time is read from the database each time, so nothing is lost on a restart.
 */
class QueueLoop(
    scope: CoroutineScope,
    /** Drains the queue; true when links are left because the network is not there (or not allowed). */
    private val drain: suspend () -> Boolean,
    /** Epoch millis of the next scheduled start, or null. */
    private val nextStart: suspend () -> Long?,
    private val retryMs: Long = 20_000,
    /** Longest sleep: a computer that was asleep, or whose clock was set, must notice a start time. */
    private val napMs: Long = 30_000,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private val job = scope.launch(start = CoroutineStart.LAZY) {
        var pause: Long? = null
        while (true) {
            val sleep = pause
            if (sleep == null) wake.receive() else withTimeoutOrNull(sleep) { wake.receive() }
            pause = try {
                if (drain()) retryMs else nextStart()?.let { (it - now()).coerceIn(MIN_PAUSE_MS, napMs) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.write('E', "QueueLoop", "the queue stopped, trying again", e)
                retryMs
            }
        }
    }

    /** Looks at the queue now, or right after the run that is going on. */
    fun wake() {
        wake.trySend(Unit)
        job.start()
    }

    private companion object {
        const val MIN_PAUSE_MS = 500L
    }
}
