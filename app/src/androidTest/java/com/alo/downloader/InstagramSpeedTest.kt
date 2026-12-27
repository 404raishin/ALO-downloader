package com.alo.downloader

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alo.downloader.core.engine.EngineResult
import com.alo.downloader.core.instagram.InstagramFile
import com.alo.downloader.core.instagram.InstagramPageResult
import com.alo.downloader.core.instagram.InstagramPost
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.PageMediaRef
import com.alo.downloader.di.AppEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Times the parts of an Instagram download on made-up pages and the repository's test files, and
 * logs them as `##### SPEED` lines. The pauses between posts are calculated in SitePaceTest.
 */
@RunWith(AndroidJUnit4::class)
class InstagramSpeedTest {
    private val graph = EntryPointAccessors.fromApplication(Fixtures.context, AppEntryPoint::class.java)
    private val postUrl = "https://www.instagram.com/p/ALOspeed/"

    private suspend fun timed(name: String, times: Int = 3, block: suspend () -> Unit) {
        val took = (1..times).map {
            val start = SystemClock.elapsedRealtime()
            block()
            SystemClock.elapsedRealtime() - start
        }.sorted()
        Log.i("ALO-LIVE", "##### SPEED $name median=${took[times / 2]}ms all=$took")
    }

    /** As up to beta.18: one file after another, videos through yt-dlp. */
    private suspend fun oneByOne(post: InstagramPost) {
        val job = Fixtures.job(postUrl, platform = Platform.INSTAGRAM)
        val engine = graph.pageMediaEngine().apply { begin(job.taskId) }
        post.files.forEachIndexed { i, f ->
            val dir = File(job.workDir, "$i").apply { mkdirs() }
            val ref = PageMediaRef(f.url, if (f.isVideo) MediaKind.VIDEO else MediaKind.IMAGE, "file $i")
            assertTrue(engine.downloadOne(job, ref, dir, {}, i) is EngineResult.Success)
        }
        job.workDir.deleteRecursively()
    }

    private suspend fun now(post: InstagramPost) {
        val job = Fixtures.job(postUrl, platform = Platform.INSTAGRAM)
        graph.pageMediaEngine().begin(job.taskId)
        val result = graph.instagramEngine().save(post, job) {}
        assertTrue("$result", result is EngineResult.Success)
        assertTrue("$result", (result as EngineResult.Success).files.size == post.files.size)
        job.workDir.deleteRecursively()
    }

    @Test
    fun partsOfADownload() = runBlocking {
        val page = """<!DOCTYPE html><html><body><script type="application/json">
            {"xdt_api__v1__media__shortcode__web_info":{"items":[{"code":"ALOspeed","user":{"username":"alo.test"},
            "image_versions2":{"candidates":[{"url":"https://cdn.example/a.jpg","width":9,"height":9}]}}]}}</script></body></html>"""
        timed("open a post (test page)") {
            val result = graph.instagramBrowser().open(postUrl, html = page)
            assertTrue("$result", result is InstagramPageResult.Found)
        }
        val video = InstagramPost("ALOspeed", "alo.test", "", listOf(InstagramFile(Fixtures.clipUrl, true, 360, null)))
        val album = InstagramPost("ALOspeed", "alo.test", "", List(10) { InstagramFile(Fixtures.imageUrl, false, 100, null) })
        timed("one video, before") { oneByOne(video) }
        timed("one video, now") { now(video) }
        timed("album of 10 photos, before") { oneByOne(album) }
        timed("album of 10 photos, now") { now(album) }
    }
}
