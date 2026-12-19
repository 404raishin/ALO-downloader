package com.alo.downloader.core.router

import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineSwitchesTest {
    @Test
    fun `methods that are off are skipped in the chain`() {
        val url = "https://example.com/video/1"
        val noYt = EngineSwitches(ytDlp = false)
        assertEquals(listOf(EngineType.GALLERY_DL), EngineRouter.route(url, Platform.GENERIC, available = noYt.routable))
        val noGdl = EngineSwitches(galleryDl = false)
        assertEquals(listOf(EngineType.YT_DLP), EngineRouter.route(url, Platform.GENERIC, available = noGdl.routable))
        val none = EngineSwitches(ytDlp = false, galleryDl = false)
        assertTrue(EngineRouter.route(url, Platform.GENERIC, available = none.routable).isEmpty())
        assertEquals(listOf(EngineType.YT_DLP, EngineType.GALLERY_DL), none.turnedOff(listOf(EngineType.YT_DLP, EngineType.GALLERY_DL)))
        // Telegram has no switch.
        assertEquals(listOf(EngineType.TELEGRAM), EngineRouter.route("https://t.me/c/1", Platform.TELEGRAM, available = none.routable))
    }

    @Test
    fun `all off only when every method is off`() {
        assertFalse(EngineSwitches().allOff)
        assertFalse(EngineSwitches(ytDlp = false, galleryDl = false).allOff)
        assertTrue(EngineSwitches(ytDlp = false, galleryDl = false, pageScan = false).allOff)
    }
}
