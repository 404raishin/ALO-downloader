package com.alo.downloader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alo.downloader.core.engine.EngineResult
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.PickerRules
import com.alo.downloader.di.AppEntryPoint
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.engine.gallerydl.GalleryDlEngine
import com.alo.downloader.engine.gallerydl.GalleryDlLister
import com.alo.downloader.engine.gallerydl.GalleryDlRuntime
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The media picker on a real page: `testdata/alo-test-page.html` holds two videos and one
 * image. Listing goes through the real engines, then only the picked item is downloaded.
 */
@RunWith(AndroidJUnit4::class)
class MediaPickerInstrumentedTest {
    private val graph = EntryPointAccessors.fromApplication(Fixtures.context, AppEntryPoint::class.java)
    private val pageUrl get() = "${Fixtures.base}/alo-test-page.html"

    @Test
    fun websitePageIsListedAndOnlyThePickedVideoIsDownloaded() = runBlocking {
        val listing = graph.mediaLister().listForPicker(pageUrl, Fixtures.quietOptions(), null)
        assertNotNull("the page was not listed", listing)
        listing!!
        assertEquals(EngineType.YT_DLP, listing.engine)
        assertEquals(listOf(1, 2), listing.items.map { it.index })
        assertTrue(listing.items.all { it.kind == MediaKind.VIDEO })

        // Saved in a folder chosen in the picker, without the "Other" platform folder around it.
        val options = PickerRules.applySelection(Fixtures.quietOptions(), listing, setOf(2), "alo-test/Picked")!!
        val manager = graph.downloadManager()
        val id = manager.enqueue(listOf(DownloadManager.Request(pageUrl, options = options, forcedEngine = listing.engine))).single()
        try {
            val task = withTimeout(180_000) {
                var t = graph.taskDao().get(id)
                while (t == null || !t.status.isFinished) {
                    delay(500)
                    t = graph.taskDao().get(id)
                }
                t
            }
            assertEquals("${task.errorReason}: ${task.errorMessage} (${task.attempts})", DownloadStatus.COMPLETED, task.status)
            assertEquals("yt-dlp", task.engine)
            val stored = graph.fileDao().forTask(id)
            assertEquals("only the picked video", 1, stored.size)
            assertTrue(stored.single().location, stored.single().location.endsWith("ALO/alo-test/Picked"))
        } finally {
            manager.delete(id, deleteFiles = true)
        }
    }

    @Test
    fun knownPlatformsAndSingleFilesSkipThePicker() = runBlocking {
        val lister = graph.mediaLister()
        // A direct file is one item: downloaded straight away.
        assertNull(lister.listForPicker(Fixtures.clipUrl, Fixtures.quietOptions(), null))
        // Instagram is never listed (no network needed to decide that).
        assertNull(lister.listForPicker("https://www.instagram.com/p/ABCDEFG/", Fixtures.quietOptions(), null))
    }

    @Test
    fun galleryDlListsThePageAndDownloadsOnlyThePickedImage() = runBlocking {
        val result = graph.galleryDlLister().list("generic:$pageUrl", Fixtures.quietOptions(), null)
        assertTrue("listing failed: $result", result is GalleryDlLister.Result.Listed)
        val parsed = (result as GalleryDlLister.Result.Listed).listing
        assertFalse(parsed.hasChildLinks)
        val items = parsed.listing.items
        assertEquals(listOf(MediaKind.VIDEO, MediaKind.VIDEO, MediaKind.IMAGE), items.map { it.kind })
        val image = items.single { it.kind == MediaKind.IMAGE }

        val options = PickerRules.applySelection(Fixtures.quietOptions(), parsed.listing, setOf(image.index))!!
        val job = Fixtures.job("generic:$pageUrl", options)
        try {
            val download = GalleryDlEngine(GalleryDlRuntime(Fixtures.context)).download(job) { }
            assertTrue("download failed: $download", download is EngineResult.Success)
            val files = (download as EngineResult.Success).files
            assertEquals(1, files.size)
            assertEquals("png", files.single().extension)
        } finally {
            job.workDir.deleteRecursively()
        }
    }
}
