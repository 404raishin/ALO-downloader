package com.alo.downloader.host

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class QueueLoopTest {
    private val runs = mutableListOf<Long>()
    private var waitingForNetwork = false
    private var startAt: Long? = null

    private fun TestScope.loop(drain: suspend () -> Boolean = { waitingForNetwork }) = QueueLoop(
        backgroundScope,
        drain = {
            runs += currentTime
            if (startAt?.let { it <= currentTime } == true) startAt = null
            drain()
        },
        nextStart = { startAt },
        now = { currentTime },
    )

    @Test
    fun `sleeps until woken and never loses a wake during a run`() = runTest {
        val running = CompletableDeferred<Unit>()
        val loop = loop { if (runs.size == 1) running.await(); false }
        advanceTimeBy(100_000)
        assertEquals(emptyList(), runs)
        loop.wake()
        runCurrent()
        repeat(3) { loop.wake() }
        running.complete(Unit)
        advanceTimeBy(100_000)
        assertEquals(2, runs.size)
        loop.wake()
        runCurrent()
        assertEquals(3, runs.size)
    }

    @Test
    fun `tries again while the network is away`() = runTest {
        waitingForNetwork = true
        loop().wake()
        advanceTimeBy(45_000)
        assertEquals(listOf(0L, 20_000L, 40_000L), runs)
        waitingForNetwork = false
        advanceTimeBy(20_000)
        advanceTimeBy(200_000)
        assertEquals(listOf(0L, 20_000L, 40_000L, 60_000L), runs)
    }

    @Test
    fun `a start time left from an earlier session is met`() = runTest {
        startAt = 70_000
        loop().wake()
        advanceTimeBy(200_000)
        assertEquals(listOf(0L, 30_000L, 60_000L, 70_000L), runs)
    }

    @Test
    fun `an error does not end the queue`() = runTest {
        loop { if (runs.size == 1) error("disk") else false }.wake()
        advanceTimeBy(30_000)
        assertEquals(listOf(0L, 20_000L), runs)
    }
}
