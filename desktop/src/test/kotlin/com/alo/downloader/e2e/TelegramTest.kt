package com.alo.downloader.e2e

import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.telegram.TelegramAuth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramTest : EndToEnd() {
    @Test
    fun `a public post is taken without an account`(): Unit = runBlocking {
        web.file("cdn4.telesco.pe/file/a.jpg", Shared.picture(1080, 1080, "jpg"))
        web.file("cdn4.telesco.pe/file/b.mp4", bigClip(3_000_000))
        web.page(
            "t.me/alo_test/42",
            """<a class="tgme_widget_message_photo_wrap grouped" href="https://t.me/alo_test/42?single" style="background-image:url('https://cdn4.telesco.pe/file/a.jpg')"></a>
               <a class="tgme_widget_message_video_player" href="https://t.me/alo_test/43?single"><video src="https://cdn4.telesco.pe/file/b.mp4?token=1" class="tgme_widget_message_video js-message_video"></video></a>""",
            """<meta property="og:title" content="ALO 测试 &amp; Co"><meta property="og:description" content="Look at this">""",
        )
        val done = download("https://t.me/alo_test/42")
        assertEquals(EngineType.TELEGRAM.id, done.engine)
        assertEquals(2, files(done.id).size)
        assertTrue("${saved()}", saved().all { it.startsWith("Telegram/") })
        assertEquals(3_000_000L, files(done.id).single { it.mimeType == "video/mp4" }.sizeBytes)
        assertTrue(download("https://t.me/alo_test/42").alreadyDownloaded)
    }

    @Test
    fun `a private post asks for the login`(): Unit = runBlocking {
        val failed = finished(queue("https://t.me/c/1234567890/55").single(), DownloadStatus.FAILED)
        assertEquals("${failed.errorMessage} ${failed.attempts}", FailureReason.LOGIN_REQUIRED, failed.errorReason)
    }

    /** Made-up keys: they are only checked once a phone number is sent, which never happens here. */
    @Test
    fun `TDLib starts and asks for the phone number`(): Unit = runBlocking {
        val telegram = app.telegram()
        try {
            telegram.configure("12345", "0123456789abcdef0123456789abcdef")
            val state = withTimeoutOrNull(30_000) { telegram.auth.first { it != TelegramAuth.Starting && it != TelegramAuth.NotConfigured } }
            assertEquals("${telegram.auth.value}", TelegramAuth.WaitPhone, state)
        } finally {
            telegram.reset()
        }
        assertEquals(TelegramAuth.NotConfigured, telegram.auth.value)
        assertTrue(!telegram.dataDir.exists())
    }
}
