package com.alo.downloader.host

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WhileAllowedTest {
    @Test
    fun `stops the downloads when the network stays away`() = runTest {
        var ended = false
        assertTrue(drainWhileAllowed({ currentTime < 60_000 }) { try { awaitCancellation() } finally { ended = true } })
        assertTrue(ended)
        assertEquals(70_000, currentTime)
    }

    @Test
    fun `a short gap changes nothing`() = runTest {
        assertFalse(drainWhileAllowed({ currentTime !in 9_000..21_000 || currentTime == 15_000L }) { delay(60_000); false })
        assertEquals(60_000, currentTime)
    }

    @Test
    fun `errors come through`() = runTest {
        assertFailsWith<IllegalStateException> { drainWhileAllowed({ true }) { error("disk") } }
    }
}
