package com.alo.downloader.ui.common

import com.alo.downloader.R
import com.alo.downloader.core.engine.Impersonation
import com.alo.downloader.core.engine.PlayCapture
import com.alo.downloader.core.instagram.InstagramPage
import com.alo.downloader.core.instagram.InstagramPageRaw
import com.alo.downloader.core.instagram.InstagramPageResult
import com.alo.downloader.engine.gallerydl.GalleryDlEngine
import com.alo.downloader.engine.ytdlp.YtDlpEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EngineTextTest {
    @Test
    fun `the engines' own lines have a translation`() {
        listOf(
            PlayCapture.PROGRESS_LINE, PlayCapture.FALLBACK_LINE, Impersonation.RETRY_LINE, GalleryDlEngine.GENERIC_LINE,
            YtDlpEngine.RETRY_DEFAULT_CLIENTS, YtDlpEngine.RETRY_WITHOUT_ARIA2C, YtDlpEngine.RETRY_WITHOUT_SUBTITLES,
        ).forEach { assertNotNull(it, EngineText.find(it)) }
    }

    @Test
    fun `every way an Instagram page fails has a translation`() {
        for (status in listOf(200, 401, 403, 404, 429)) {
            val failed = InstagramPage.read(InstagramPageRaw(null, status, sessionAlive = true)) as InstagramPageResult.Failed
            assertNotNull(failed.message, EngineText.find(failed.message))
        }
    }

    @Test
    fun `numbers are carried over`() {
        assertEquals(R.string.engine_text_file_of to listOf("2", "10"), EngineText.find("[ALO] File 2 of 10"))
        val summary = PlayCapture.summary(listOf(360), listOf(720, 1080), used = true)
        assertEquals(R.string.engine_text_quality_best to listOf("1080"), EngineText.find(summary))
    }

    @Test
    fun `other output stays as it is`() {
        assertNull(EngineText.find("ERROR: [generic] Unable to download webpage"))
    }
}
