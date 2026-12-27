package com.alo.downloader.core.util

/**
 * Keeps the transfers that share it at [bytesPerSecond] together: report each block read with
 * [take] and wait as long as it says.
 */
class Throttle(private val bytesPerSecond: Long, private val nanoTime: () -> Long = System::nanoTime) {
    private var paidUntil = nanoTime()

    /** Books [bytes] just read; returns the milliseconds to wait before reading on. */
    @Synchronized
    fun take(bytes: Int): Long {
        val now = nanoTime()
        // Time the network took counts, but a long stall must not turn into a long burst.
        paidUntil = maxOf(paidUntil, now - MAX_CREDIT_NANOS) + (bytes * 1e9 / bytesPerSecond).toLong()
        return ((paidUntil - now) / 1_000_000).coerceAtLeast(0)
    }

    /** Bytes to read at once: small enough that a slow limit does not mean minute-long waits. */
    fun blockSize(max: Int): Int = (bytesPerSecond / 4).coerceIn(minOf(1024L, max.toLong()), max.toLong()).toInt()

    companion object {
        private const val MAX_CREDIT_NANOS = 1_000_000_000L
        private val LIMIT = Regex("""^(\d+(?:\.\d+)?)([KMG]?)$""", RegexOption.IGNORE_CASE)

        /** Bytes per second of the speed limit setting ("500K", "2M"), counted as yt-dlp does; null for no limit. */
        fun bytesPerSecond(limit: String?): Long? {
            val (number, unit) = LIMIT.find(limit?.trim().orEmpty())?.destructured ?: return null
            val factor = when (unit.uppercase()) {
                "K" -> 1024L
                "M" -> 1024L * 1024
                "G" -> 1024L * 1024 * 1024
                else -> 1L
            }
            return (number.toDouble() * factor).toLong().takeIf { it > 0 }
        }

        fun of(limit: String?): Throttle? = bytesPerSecond(limit)?.let { Throttle(it) }
    }
}
