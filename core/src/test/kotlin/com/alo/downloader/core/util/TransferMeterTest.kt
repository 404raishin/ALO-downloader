package com.alo.downloader.core.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransferMeterTest {
    @Test
    fun speedAndTimeLeftFromRecentBytes() {
        var now = 0L
        val meter = TransferMeter(clock = { now })
        assertNull(meter.update(0, 10L * 1024 * 1024).speed)
        now = 1_000
        val reading = meter.update(1024L * 1024, 10L * 1024 * 1024)
        assertEquals("1.00MiB/s", reading.speed)
        assertEquals(9L, reading.etaSeconds)
    }

    @Test
    fun oldSamplesLeaveTheWindow() {
        var now = 0L
        val meter = TransferMeter(clock = { now }, windowMs = 2_000)
        meter.update(0, -1)
        now = 1_000; meter.update(10L * 1024 * 1024, -1) // a fast first second
        now = 5_000; meter.update(11L * 1024 * 1024, -1)
        now = 6_000
        val reading = meter.update(12L * 1024 * 1024, -1)
        assertEquals("1.00MiB/s", reading.speed)
        assertNull(reading.etaSeconds)
    }

    @Test
    fun formatsUnits() {
        assertEquals("512.00B/s", TransferMeter.formatSpeed(512.0))
        assertEquals("1.50KiB/s", TransferMeter.formatSpeed(1536.0))
    }
}
