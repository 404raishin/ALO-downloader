package com.alo.downloader.core.update

import com.alo.downloader.core.model.DownloadError
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfUpdatePolicyTest {
    private val now = 10 * SelfUpdatePolicy.MIN_INTERVAL_MS
    private fun error(reason: FailureReason) = DownloadError(reason, "x")

    @Test
    fun `extractor failures trigger one update`() {
        for (reason in listOf(FailureReason.UNKNOWN, FailureReason.NO_MEDIA, FailureReason.UNSUPPORTED_URL, FailureReason.RATE_LIMITED, FailureReason.LOGIN_REQUIRED)) {
            assertTrue(reason.name, SelfUpdatePolicy.shouldUpdate(error(reason), listOf(EngineType.YT_DLP), 0, now))
        }
        assertTrue(SelfUpdatePolicy.shouldUpdate(error(FailureReason.UNKNOWN), listOf(EngineType.GALLERY_DL), 0, now))
    }

    @Test
    fun `failures an update cannot fix do not`() {
        for (reason in listOf(FailureReason.NETWORK, FailureReason.STORAGE, FailureReason.CANCELED, FailureReason.GEO_BLOCKED, FailureReason.COOKIE_EXPIRED)) {
            assertFalse(reason.name, SelfUpdatePolicy.shouldUpdate(error(reason), listOf(EngineType.YT_DLP), 0, now))
        }
        assertFalse(SelfUpdatePolicy.shouldUpdate(error(FailureReason.UNKNOWN), listOf(EngineType.TELEGRAM), 0, now))
    }

    @Test
    fun `not again within the interval`() {
        val err = error(FailureReason.UNKNOWN)
        assertFalse(SelfUpdatePolicy.shouldUpdate(err, listOf(EngineType.YT_DLP), now - 1000, now))
        assertTrue(SelfUpdatePolicy.shouldUpdate(err, listOf(EngineType.YT_DLP), now - SelfUpdatePolicy.MIN_INTERVAL_MS, now))
    }
}
