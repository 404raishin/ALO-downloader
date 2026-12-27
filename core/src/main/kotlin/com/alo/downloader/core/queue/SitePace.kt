package com.alo.downloader.core.queue

import kotlin.random.Random

/**
 * How long the pauses are. The first [shortRun] downloads after a quiet time wait only [short]:
 * someone opening a few posts is ordinary, dozens in a row are not.
 */
enum class PaceSpeed(
    internal val shortRun: Int,
    internal val short: LongRange,
    internal val pause: LongRange,
    internal val rest: LongRange,
    internal val restEvery: Int,
) {
    STEADY(0, 8_000L..20_000L, 8_000L..20_000L, 60_000L..150_000L, 12),
    NORMAL(5, 3_000L..7_000L, 6_000L..14_000L, 40_000L..90_000L, 15),
    FAST(5, 2_000L..4_000L, 2_500L..6_000L, 20_000L..45_000L, 20),
}

/**
 * Spaces downloads that use the same account: a random pause after each one and a longer rest
 * after a run of them, so a batch of dozens is not one burst.
 */
class SitePace(private val random: Random = Random.Default) {
    private var readyAt = 0L
    private var inRow = 0

    /** Milliseconds to wait at [now] before the next download may start. */
    @Synchronized
    fun waitMillis(now: Long): Long = (readyAt - now).coerceIn(0L, LONGEST_REST)

    /** Call when a download has ended, however it ended. */
    @Synchronized
    fun finished(now: Long, speed: PaceSpeed) {
        // A long idle time is a rest of its own.
        inRow = if (now - readyAt > LONGEST_REST) 1 else inRow + 1
        val range = when {
            inRow % speed.restEvery == 0 -> speed.rest
            inRow <= speed.shortRun -> speed.short
            else -> speed.pause
        }
        readyAt = now + random.nextLong(range.first, range.last + 1)
    }

    private companion object {
        val LONGEST_REST = PaceSpeed.entries.maxOf { it.rest.last }
    }
}
