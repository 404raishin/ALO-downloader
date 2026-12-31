package com.alo.downloader.core.util

import java.util.Locale

/**
 * Turns "bytes done so far" into a speed and time-left estimate for the progress line.
 * The speed is averaged over a sliding window so one slow or fast moment does not jump the
 * number around. Thread-safe: parallel downloads report into one meter.
 */
class TransferMeter(
    private val clock: () -> Long = System::currentTimeMillis,
    private val windowMs: Long = 3_000,
) {
    private val samples = ArrayDeque<Pair<Long, Long>>() // time ms, bytes done

    @Synchronized
    fun update(doneBytes: Long, totalBytes: Long): Reading {
        val now = clock()
        samples.addLast(now to doneBytes)
        while (samples.size > 2 && now - samples.first().first > windowMs) samples.removeFirst()
        val (t0, b0) = samples.first()
        val elapsed = now - t0
        if (elapsed < MIN_SPAN_MS || doneBytes <= b0) return Reading(null, null)
        val bytesPerSec = (doneBytes - b0) * 1000.0 / elapsed
        val eta = if (totalBytes > doneBytes) ((totalBytes - doneBytes) / bytesPerSec).toLong() else null
        return Reading(formatSpeed(bytesPerSec), eta)
    }

    data class Reading(val speed: String?, val etaSeconds: Long?)

    companion object {
        private const val MIN_SPAN_MS = 500L

        /** Same style yt-dlp prints, so every engine's speed looks alike in the list. */
        fun formatSpeed(bytesPerSec: Double): String {
            val units = listOf("B/s", "KiB/s", "MiB/s", "GiB/s")
            var value = bytesPerSec
            var unit = 0
            while (value >= 1024 && unit < units.lastIndex) {
                value /= 1024
                unit++
            }
            return String.format(Locale.US, "%.2f%s", value, units[unit])
        }
    }
}

/** Time left as `m:ss` or `h:mm:ss`. */
fun formatEta(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
