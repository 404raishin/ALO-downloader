package com.alo.downloader

import android.net.Uri
import coil3.SingletonImageLoader
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.video.videoFramePercent
import com.alo.downloader.ui.common.thumbnailSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.di.AppEntryPoint
import com.alo.downloader.download.DownloadManager
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End to end through the real app graph: DownloadManager → WorkManager queue worker →
 * router → yt-dlp → MediaStore → Room history.
 */
@RunWith(AndroidJUnit4::class)
class DownloadPipelineTest {
    private val graph = EntryPointAccessors.fromApplication(Fixtures.context, AppEntryPoint::class.java)

    @Test
    fun queuedLinkEndsUpInDownloadsFolder() = runBlocking {
        val manager = graph.downloadManager()
        val id = manager.enqueue(listOf(DownloadManager.Request(Fixtures.clipUrl, options = Fixtures.quietOptions()))).single()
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
            val files = graph.fileDao().forTask(id)
            assertEquals(1, files.size)
            assertTrue(files[0].location, files[0].location.endsWith("ALO/Other"))
            val bytes = Fixtures.context.contentResolver.openInputStream(Uri.parse(files[0].uri))!!.use { it.readBytes() }
            assertTrue(bytes.size > 1000)

            // The task card's picture comes from the downloaded video itself (a frame of it).
            val source = thumbnailSource(files, task.thumbnailUrl)
            assertEquals(files[0].uri, source)
            val request = ImageRequest.Builder(Fixtures.context).data(source).videoFramePercent(0.1).size(192, 120).build()
            val result = SingletonImageLoader.get(Fixtures.context).execute(request)
            assertTrue("thumbnail failed: ${(result as? ErrorResult)?.throwable}", result is SuccessResult)
        } finally {
            manager.delete(id, deleteFiles = true)
        }
    }
}
