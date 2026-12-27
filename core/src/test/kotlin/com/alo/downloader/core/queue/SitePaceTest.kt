package com.alo.downloader.core.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SitePaceTest {
    private fun waits(speed: PaceSpeed, count: Int, seed: Int = 1): List<Long> {
        val pace = SitePace(Random(seed))
        var now = 1_000_000L
        assertEquals(0, pace.waitMillis(now))
        return (1..count).map {
            now += 5_000
            pace.finished(now, speed)
            pace.waitMillis(now).also { now += it }
        }
    }

    @Test
    fun `every speed pauses after each download and rests after a run`() {
        for (speed in PaceSpeed.entries) {
            val waits = waits(speed, 40)
            waits.forEachIndexed { i, w ->
                val expected = when {
                    (i + 1) % speed.restEvery == 0 -> speed.rest
                    i < speed.shortRun -> speed.short
                    else -> speed.pause
                }
                assertTrue("$speed wait ${i + 1}: $w", w in expected)
            }
            assertTrue(waits.distinct().size > 30)
        }
    }

    @Test
    fun `even the fastest speed keeps gaps`() {
        assertTrue(waits(PaceSpeed.FAST, 200).all { it >= 2_000 })
    }

    @Test
    fun `nothing to wait for after a break, and the short pauses are back`() {
        val pace = SitePace(Random(1))
        repeat(8) { pace.finished(it * 1_000L, PaceSpeed.NORMAL) }
        assertEquals(0, pace.waitMillis(300_000))
        pace.finished(300_000, PaceSpeed.NORMAL)
        assertTrue(pace.waitMillis(300_000) in PaceSpeed.NORMAL.short)
    }

    @Test
    fun `a clock set back cannot block the queue`() {
        val pace = SitePace(Random(1))
        pace.finished(10_000_000, PaceSpeed.STEADY)
        assertTrue(pace.waitMillis(0) <= PaceSpeed.STEADY.rest.last)
    }

    /** Prints the pauses of typical batches; the numbers in the change log come from here. */
    @Test
    fun `pauses of a batch`() {
        for (speed in PaceSpeed.entries) for (posts in listOf(1, 5, 12, 50)) {
            // No pause before the first post.
            val totals = (1..500).map { seed -> waits(speed, posts, seed).dropLast(1).sum() / 1_000 }.sorted()
            println("PACE $speed posts=$posts median=${totals[250]}s p5=${totals[25]}s p95=${totals[475]}s")
        }
    }
}
