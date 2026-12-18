package com.alo.downloader.core.model

import com.alo.downloader.core.engine.ErrorClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorLogTest {

    @Test
    fun `cap keeps the end of a long log`() {
        val text = "a".repeat(50) + "ERROR: the real cause"
        val capped = ErrorLog.cap(text, max = 30)
        assertEquals(30, capped.length)
        assertTrue(capped.startsWith("…"))
        assertTrue(capped.endsWith("ERROR: the real cause"))
        assertEquals("short", ErrorLog.cap("  short \n"))
    }

    @Test
    fun `engine error keeps the whole output, message keeps the summary`() {
        val out = "[info] a\nWARNING: something\nERROR: boom"
        val error = ErrorClassifier.toError(out, EngineType.YT_DLP)
        assertEquals("ERROR: boom", error.message)
        assertEquals(out, error.log)
    }

    @Test
    fun `combined log names each engine`() {
        val log = ErrorLog.combine(
            listOf(
                DownloadError(FailureReason.SITE_BLOCKED, "ERROR: 403", EngineType.YT_DLP, "WARNING: w\nERROR: 403"),
                DownloadError(FailureReason.UNSUPPORTED_URL, "[error] Unsupported URL", EngineType.GALLERY_DL),
            ),
        )
        assertTrue(log.contains("=== ${EngineType.YT_DLP.displayName}: SITE_BLOCKED ===\nWARNING: w\nERROR: 403"))
        assertTrue(log.contains("=== ${EngineType.GALLERY_DL.displayName}: UNSUPPORTED_URL ===\n[error] Unsupported URL"))
    }

    @Test
    fun `report has the link, reason, attempts and log`() {
        val report = ErrorLog.report("https://example.com/v", FailureReason.SITE_BLOCKED, "yt-dlp ✗", "m", "the log", "1.0")
        assertEquals("ALO Downloader 1.0\nURL: https://example.com/v\nReason: SITE_BLOCKED\nAttempts: yt-dlp ✗\n\nthe log", report)
        assertTrue(ErrorLog.report("u", null, null, "only message", null, "1.0").endsWith("only message"))
    }
}
