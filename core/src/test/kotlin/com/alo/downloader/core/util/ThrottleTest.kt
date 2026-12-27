package com.alo.downloader.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThrottleTest {
    private var now = 5_000_000_000L
    private fun pass(ms: Long) { now += ms * 1_000_000 }

    @Test
    fun `reads the speed limit setting`() {
        assertEquals(512_000L, Throttle.bytesPerSecond("500K"))
        assertEquals(1_572_864L, Throttle.bytesPerSecond(" 1.5m "))
        assertEquals(1_073_741_824L, Throttle.bytesPerSecond("1G"))
        assertEquals(800L, Throttle.bytesPerSecond("800"))
        listOf(null, "", "0", "0K", "fast").forEach { assertNull(it, Throttle.bytesPerSecond(it)) }
    }

    @Test
    fun `files sharing it stay at the limit together`() {
        val throttle = Throttle(1000) { now }
        assertEquals(500, throttle.take(500))
        assertEquals("the other file's bytes count too", 1000, throttle.take(500))
        pass(1000)
        assertEquals(250, throttle.take(250))
    }

    @Test
    fun `time spent on the network counts, a stall gives no long burst`() {
        val throttle = Throttle(1000) { now }
        pass(300)
        assertEquals(200, throttle.take(500))
        pass(60_000)
        assertEquals(1000, throttle.take(2000))
    }

    @Test
    fun `a slow limit reads small blocks`() {
        assertEquals(1024, Throttle(100).blockSize(65536))
        assertEquals(25_600, Throttle(102_400).blockSize(65536))
        assertEquals(65536, Throttle(10_000_000).blockSize(65536))
    }
}
