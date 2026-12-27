package com.alo.downloader.core.queue

import kotlin.random.Random

/**
 * Spaces downloads that use the same account: a random pause after each one and a longer rest
 * after a run of them, so a batch of dozens is not one burst.
 */
class SitePace(private val random: Random = Random.Default) {
    private var readyAt = 0L
    private var inRow = 0

    /** Milliseconds to wait at [now] before the next download may start. */
    @Synchronized
    fun waitMillis(now: Long): Long = (readyAt - now).coerceIn(0L, REST_MS.last)

    /** Call when a download has ended, however it ended. */
    @Synchronized
    fun finished(now: Long) {
        // A long idle time is a rest of its own.
        inRow = if (now - readyAt > REST_MS.last) 1 else inRow + 1
        val range = if (inRow % REST_EVERY == 0) REST_MS else PAUSE_MS
        readyAt = now + random.nextLong(range.first, range.last + 1)
    }

    companion object {
        val PAUSE_MS = 8_000L..20_000L
        val REST_MS = 60_000L..150_000L
        const val REST_EVERY = 12
    }
}
