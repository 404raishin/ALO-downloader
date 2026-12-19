package com.alo.downloader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alo.downloader.core.engine.EngineResult
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.PageMedia
import com.alo.downloader.core.picker.PickerRules
import com.alo.downloader.di.AppEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.URL

/**
 * The last fallback for unsupported websites, on `testdata/alo-test-scan-page.html`, whose picture
 * and video are only added by script: gallery-dl (also its generic extractor) finds nothing, the
 * background browser finds both, and the picked files download with the page as Referer.
 * Also checks that gallery-dl falls back to its generic extractor on its own.
 */
@RunWith(AndroidJUnit4::class)
class PageScanInstrumentedTest {
    private val graph = EntryPointAccessors.fromApplication(Fixtures.context, AppEntryPoint::class.java)
    private val scanPageUrl get() = "${Fixtures.base}/alo-test-scan-page.html"
    private val staticPageUrl get() = "${Fixtures.base}/alo-test-page.html"

    @Test
    fun galleryDlFindsNothingButTheBrowserFindsBothAndDownloadsThem() = runBlocking {
        val gdlJob = Fixtures.job(scanPageUrl)
        try {
            val gdl = graph.galleryDlEngine().download(gdlJob) { }
            assertTrue("gallery-dl should find nothing: $gdl", gdl is EngineResult.Failure)
            val reason = (gdl as EngineResult.Failure).error.reason
            assertTrue("page scan should be offered after $reason", PageMedia.offerAfterFailure(Platform.GENERIC, reason))
        } finally {
            gdlJob.workDir.deleteRecursively()
        }

        // raw.githubusercontent.com serves .html as plain text, so hand the page to the browser
        // as HTML with its real address as the base.
        val html = withContext(Dispatchers.IO) { URL(scanPageUrl).readText() }
        val scan = graph.pageMediaScanner().scan(scanPageUrl, html = html, timeoutMs = 20_000)
        val listing = PageMedia.listing(scan)
        assertEquals(EngineType.BROWSER, listing.engine)
        assertEquals("ALO page scan test", listing.title)
        val urls = listing.items.map { it.url }
        assertTrue("script video not found: $urls", "${Fixtures.base}/alo-test-clip.mp4?from=script" in urls)
        assertTrue("script picture not found: $urls", "${Fixtures.base}/alo-test-image.png?from=script" in urls)
        assertEquals(MediaKind.VIDEO, listing.items.first().kind)

        val options = PickerRules.applySelection(Fixtures.quietOptions(), listing, listing.items.map { it.index })!!
        val job = Fixtures.job(scanPageUrl, options)
        try {
            val result = graph.pageMediaEngine().download(job) { }
            assertTrue("download failed: $result", result is EngineResult.Success)
            val files = (result as EngineResult.Success).files
            assertEquals(files.toString(), setOf("mp4", "png"), files.map { it.extension }.toSet())
            assertTrue(files.all { it.length() > 0 })
            // One folder per grab: <domain>/<page title + date>, kept below the download folder.
            val batch = files.first().parentFile!!
            assertTrue(files.all { it.parentFile == batch })
            assertEquals("raw.githubusercontent.com", batch.parentFile!!.name)
            assertEquals(job.workDir, batch.parentFile!!.parentFile)
            assertTrue(batch.name, batch.name.startsWith("ALO page scan test 20"))
        } finally {
            job.workDir.deleteRecursively()
        }
    }

    @Test
    fun galleryDlUsesItsGenericExtractorForUnsupportedWebsites() = runBlocking {
        // The plain page URL: gallery-dl has no extractor for it and must retry with "generic:".
        val options = Fixtures.quietOptions().copy(downloadPlaylist = true, playlistItems = "3")
        val job = Fixtures.job(staticPageUrl, options)
        try {
            val result = graph.galleryDlEngine().download(job) { }
            assertTrue("generic extractor did not run: $result", result is EngineResult.Success)
            assertEquals("png", (result as EngineResult.Success).files.single().extension)
        } finally {
            job.workDir.deleteRecursively()
        }
    }
}
