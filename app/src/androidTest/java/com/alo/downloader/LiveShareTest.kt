package com.alo.downloader

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.di.AppEntryPoint
import com.alo.downloader.download.DownloadManager
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real public videos, queued exactly the way the share sheet queues them (default options,
 * router, fallback engine, MediaStore). One test per platform, logged under `ALO-LIVE` as
 * a one-line verdict. The files are deleted again after each test.
 *
 * Only runs with `liveSites=true`. GitHub's runner IPs are often refused by YouTube ("confirm
 * you're not a bot") and Instagram (429); those verdicts mean the site blocked the data
 * centre, not that the app is broken, and the workflow's desktop probe shows the same.
 */
@RunWith(AndroidJUnit4::class)
class LiveShareTest {
    private val graph = EntryPointAccessors.fromApplication(Fixtures.context, AppEntryPoint::class.java)

    @Before
    fun onlyWhenAsked() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveSites") == "true")
        if (!versionsLogged) {
            versionsLogged = true
            val v = runBlocking { graph.engineUpdater().versions() }
            Log.i(TAG, "##### Engines at start | yt-dlp ${v.ytDlp ?: v.ytDlpError}, gallery-dl ${v.galleryDl ?: v.galleryDlError}")
        }
    }

    private fun share(name: String, url: String) = runBlocking {
        val manager = graph.downloadManager()
        val start = System.currentTimeMillis()
        val id = manager.enqueue(listOf(DownloadManager.Request(url, priority = 1))).single()
        try {
            val task = withTimeoutOrNull(TIMEOUT_MS) {
                var t = graph.taskDao().get(id)
                while (t == null || !t.status.isFinished) {
                    delay(500)
                    t = graph.taskDao().get(id)
                }
                t
            } ?: graph.taskDao().get(id)
            val seconds = (System.currentTimeMillis() - start) / 1000.0
            val files = graph.fileDao().forTask(id)
            val verdict = if (task?.status == DownloadStatus.COMPLETED && files.isNotEmpty()) {
                "OK via ${task.engine} in %.1fs: ".format(seconds) +
                    files.joinToString { "${it.displayName} (${it.sizeBytes / 1024} KiB, ${it.location})" }
            } else {
                "FAILED after %.1fs status=${task?.status} engine=${task?.engine} reason=${task?.errorReason}: ${task?.errorMessage}; attempts=${task?.attempts}".format(seconds)
            }
            Log.i(TAG, "##### $name | $verdict")
            assertTrue("$name: $verdict", task?.status == DownloadStatus.COMPLETED && files.isNotEmpty() && files.all { it.sizeBytes > 10_000 })
        } finally {
            manager.delete(id, deleteFiles = true)
        }
    }

    @Test fun youtubeVideo() = share("YouTube video", "https://www.youtube.com/watch?v=jNQXAC9IVRw")
    @Test fun youtubeShort() = share("YouTube Short", "https://youtube.com/shorts/aDONt3ylEos")
    @Test fun xVideo() = share("X video", "https://x.com/SpaceX/status/2077785645645209727")
    @Test fun xVideoTwitterDomain() = share("X video (twitter.com link)", "https://twitter.com/BrooklynNets/status/1349794411333394432?s=20")
    @Test fun instagramReel() = share("Instagram reel", "https://www.instagram.com/reel/De3BWMGKafR/")
    @Test fun facebookVideo() = share("Facebook video", "https://www.facebook.com/cnn/videos/10155529876156509/")
    @Test fun facebookReel() = share("Facebook reel", "https://www.facebook.com/reel/1195289147628387")
    @Test fun facebookWatchLink() = share("Facebook watch link", "https://www.facebook.com/watch/?v=647537299265662")
    @Test fun threadsAlbum() = share("Threads album", "https://www.threads.com/@zuck/post/DhD-7YKEjlC")
    @Test fun threadsVideo() = share("Threads video", "https://www.threads.com/@zuck/post/DhBo9uzkuuy")
    /** The workflow's `live_links` input. */
    @Test
    fun givenLinks() {
        val links = InstrumentationRegistry.getArguments().getString("liveLinks").orEmpty().split(',').filter { it.isNotBlank() }
        assumeTrue(links.isNotEmpty())
        val failed = links.mapNotNull { runCatching { share("Given link $it", it.trim()) }.exceptionOrNull()?.message }
        assertTrue(failed.joinToString("\n"), failed.isEmpty())
    }

    @Test fun tiktokVideo() = share("TikTok video", "https://www.tiktok.com/@leenabhushan/video/6748451240264420610")
    @Test fun vimeoVideo() = share("Vimeo video", "https://vimeo.com/76979871")
    @Test fun redditVideo() = share("Reddit video", "https://www.reddit.com/r/videos/comments/6rrwyj/that_small_heart_attack/")

    /**
     * Telegram's own public channel. Post ids change, so the newest post with a photo or video
     * is picked from the channel's public web preview at test time.
     */
    @Test fun telegramPublicPost() {
        val html = java.net.URL("https://t.me/s/telegram").openStream().bufferedReader().use { it.readText() }
        val blocks = Regex("""data-post="(telegram/\d+)"""").findAll(html).toList()
        val bodies = blocks.mapIndexed { k, m ->
            val end = blocks.getOrNull(k + 1)?.range?.first ?: html.length
            m.groupValues[1] to html.substring(m.range.last, end)
        }
        // A video when there is one, so the timing shows the download speed.
        val withVideo = bodies.filter { "tgme_widget_message_video" in it.second }.map { it.first }
        val withMedia = bodies.filter { "tgme_widget_message_video" in it.second || "tgme_widget_message_photo_wrap" in it.second }.map { it.first }
        val post = withVideo.lastOrNull() ?: withMedia.lastOrNull()
        assumeTrue("no public Telegram post with media found", post != null)
        share("Telegram public post", "https://t.me/$post")
    }

    private companion object {
        var versionsLogged = false
        const val TAG = "ALO-LIVE"
        const val TIMEOUT_MS = 8 * 60_000L
    }
}
