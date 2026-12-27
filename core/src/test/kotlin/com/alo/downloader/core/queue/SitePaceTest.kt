package com.alo.downloader.core.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SitePaceTest {
    @Test
    fun `first download starts at once, later ones wait, and every twelfth is followed by a rest`() {
        val pace = SitePace(Random(1))
        var now = 1_000_000L
        assertEquals(0, pace.waitMillis(now))
        val waits = (1..24).map {
            now += 5_000
            pace.finished(now)
            pace.waitMillis(now).also { now += it }
        }
        waits.forEachIndexed { i, w ->
            assertTrue("wait ${i + 1}: $w", w in if ((i + 1) % SitePace.REST_EVERY == 0) SitePace.REST_MS else SitePace.PAUSE_MS)
        }
        assertTrue(waits.distinct().size > 20)
    }

    @Test
    fun `nothing to wait for after a break`() {
        val pace = SitePace(Random(1))
        pace.finished(0)
        assertEquals(0, pace.waitMillis(60_000))
    }

    @Test
    fun `a clock set back cannot block the queue`() {
        val pace = SitePace(Random(1))
        pace.finished(10_000_000)
        assertTrue(pace.waitMillis(0) <= SitePace.REST_MS.last)
    }
}
